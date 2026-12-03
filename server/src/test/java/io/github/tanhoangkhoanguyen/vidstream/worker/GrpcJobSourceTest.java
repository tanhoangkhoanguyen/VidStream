package io.github.tanhoangkhoanguyen.vidstream.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Assignment;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ClaimRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Done;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobType;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobsGrpc;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Lease;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Upload;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsReply;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsRequest;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Job;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Type;
import io.github.tanhoangkhoanguyen.vidstream.queue.StaleLeaseException;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a fake server over a real (plain) connection. */
class GrpcJobSourceTest {

  static final Job JOB = new Job(7, Type.CHUNK, 3, 11L, null, 2);
  static final Lease LEASE = Lease.newBuilder().setJobId(7).setLeaseVersion(2).build();

  final ConcurrentLinkedQueue<String> tokens = new ConcurrentLinkedQueue<>();
  final ConcurrentLinkedQueue<Object> requests = new ConcurrentLinkedQueue<>();
  final CountDownLatch claimCancelled = new CountDownLatch(1);
  Server server;
  GrpcJobSource source;

  class FakeServer extends JobsGrpc.JobsImplBase {
    @Override
    public void claim(ClaimRequest request, StreamObserver<Assignment> out) {
      requests.add(request);
      if (request.getSlot().equals("idle")) {
        // Never answers: the client must cancel.
        ((ServerCallStreamObserver<Assignment>) out).setOnCancelHandler(claimCancelled::countDown);
        return;
      }
      out.onNext(
          Assignment.newBuilder()
              .setLease(LEASE)
              .setType(JobType.CHUNK)
              .setDatasetId(3)
              .setVideoId(11)
              .setWorkJson("{\"fps\": 30}")
              .build());
      out.onCompleted();
    }

    @Override
    public void uploads(UploadsRequest request, StreamObserver<UploadsReply> out) {
      requests.add(request);
      out.onNext(
          UploadsReply.newBuilder()
              .addUploads(Upload.newBuilder().setUrl("https://s3.test/k").putHeaders("h", "v"))
              .build());
      out.onCompleted();
    }

    @Override
    public void heartbeat(Lease lease, StreamObserver<Done> out) {
      out.onError(Status.FAILED_PRECONDITION.asRuntimeException());
    }
  }

  @BeforeEach
  void start() throws Exception {
    ServerInterceptor recordToken =
        new ServerInterceptor() {
          @Override
          public <Q, R> ServerCall.Listener<Q> interceptCall(
              ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
            tokens.add(
                headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)));
            return next.startCall(call, headers);
          }
        };
    server =
        Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
            .addService(ServerInterceptors.intercept(new FakeServer(), recordToken))
            .build()
            .start();
    source = new GrpcJobSource(URI.create("http://localhost:" + server.getPort()), "vsw_t");
  }

  @AfterEach
  void stop() {
    source.close();
    server.shutdownNow();
  }

  @Test
  void claimSendsTheSlotAndTypesWithTheToken() {
    var assignment = source.claim("host-0", Set.of(Type.CHUNK)).orElseThrow();

    assertThat(assignment.job()).isEqualTo(JOB);
    assertThat(assignment.work().get("fps").asInt()).isEqualTo(30);
    assertThat(requests)
        .containsExactly(
            ClaimRequest.newBuilder().setSlot("host-0").addTypes(JobType.CHUNK).build());
    assertThat(tokens).containsExactly("Bearer vsw_t");
  }

  @Test
  void anInterruptCancelsAWaitingClaim() throws Exception {
    var slot = Thread.ofVirtual().start(() -> source.claim("idle", Set.of(Type.CHUNK)));
    Thread.sleep(200); // Waiting on the server.

    slot.interrupt();

    assertThat(claimCancelled.await(5, TimeUnit.SECONDS)).isTrue();
    slot.join();
  }

  @Test
  void uploadsAreTheServersPresignedPuts() {
    var uploads = source.uploads(JOB, List.of(new JobSource.Blob(0, 5, "ab")));

    assertThat(uploads)
        .containsExactly(
            new io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore.Upload(
                URI.create("https://s3.test/k"), Map.of("h", "v")));
    assertThat(((UploadsRequest) requests.peek()).getLease()).isEqualTo(LEASE);
  }

  @Test
  void aLostLeaseIsStale() {
    assertThatThrownBy(() -> source.heartbeat(JOB)).isInstanceOf(StaleLeaseException.class);
  }

  @Test
  void onlyHttpOrHttps() {
    assertThatThrownBy(() -> new GrpcJobSource(URI.create("ftp://h"), "t"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
