package io.github.tanhoangkhoanguyen.vidstream.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Assignment;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Blob;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ClaimRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.CompleteRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobType;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobsGrpc;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Lease;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ReleaseRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsRequest;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Job;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Type;
import io.github.tanhoangkhoanguyen.vidstream.queue.StaleLeaseException;
import io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore.Upload;
import io.github.tanhoangkhoanguyen.vidstream.worker.JobSource;
import io.github.tanhoangkhoanguyen.vidstream.worker.WireJson;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** In process, through the token check. */
class JobsGrpcServiceTest {

  static final Job JOB = new Job(7, Type.CHUNK, 3, 11L, "{}", 2);
  static final Lease LEASE = Lease.newBuilder().setJobId(7).setLeaseVersion(2).build();

  final JobService jobs = mock(JobService.class);
  Server server;
  ManagedChannel channel;

  @BeforeEach
  void start() throws Exception {
    var name = InProcessServerBuilder.generateName();
    var tokens = new WorkerTokens(Map.of("gcp", WorkerTokens.sha256("good")));
    server =
        InProcessServerBuilder.forName(name)
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .addService(
                ServerInterceptors.intercept(
                    new JobsGrpcService(jobs), new WorkerGrpcConfig().workerTokenCheck(tokens)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).build();
    when(jobs.leased(7, 2, "gcp:")).thenReturn(JOB);
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
  }

  static Metadata token(String token) {
    var metadata = new Metadata();
    metadata.put(
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    return metadata;
  }

  JobsGrpc.JobsBlockingStub stub(String token) {
    return JobsGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(token(token)));
  }

  static Status.Code code(Runnable call) {
    try {
      call.run();
      return Status.Code.OK;
    } catch (StatusRuntimeException e) {
      return e.getStatus().getCode();
    }
  }

  static ClaimRequest claim(String slot) {
    return ClaimRequest.newBuilder().setSlot(slot).addTypes(JobType.CHUNK).build();
  }

  @Test
  void aWorkerTokenIsRequired() {
    assertThat(code(() -> stub("bad").heartbeat(LEASE))).isEqualTo(Status.Code.UNAUTHENTICATED);
    assertThat(code(() -> JobsGrpc.newBlockingStub(channel).heartbeat(LEASE)))
        .isEqualTo(Status.Code.UNAUTHENTICATED);
  }

  @Test
  void claimWaitsForAJobThenSendsItAndEnds() {
    var work = WireJson.MAPPER.readTree("{\"first\": 0}");
    when(jobs.claim("gcp:s1", Set.of(Type.CHUNK)))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(new JobSource.Assignment(JOB, work)));

    var stream = stub("good").claim(claim("s1"));
    var assignment = stream.next();

    assertThat(assignment.getLease()).isEqualTo(LEASE);
    assertThat(assignment.getType()).isEqualTo(JobType.CHUNK);
    assertThat(assignment.getDatasetId()).isEqualTo(3);
    assertThat(assignment.getVideoId()).isEqualTo(11);
    assertThat(WireJson.MAPPER.readTree(assignment.getWorkJson())).isEqualTo(work);
    assertThat(stream.hasNext()).as("one job per stream").isFalse();
  }

  @Test
  void claimRejectsABadSlotOrNoTypes() {
    var good = stub("good");
    assertThat(code(() -> good.claim(claim("a b")).hasNext()))
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(code(() -> good.claim(ClaimRequest.newBuilder().setSlot("s").build()).hasNext()))
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  void aJobClaimedForAGoneWorkerGoesBack() throws Exception {
    var claiming = new CountDownLatch(1);
    var gone = new CountDownLatch(1);
    when(jobs.claim(eq("gcp:s1"), any()))
        .thenAnswer(call -> {
          claiming.countDown();
          gone.await();
          return Optional.of(new JobSource.Assignment(JOB, WireJson.MAPPER.readTree("{}")));
        });
    var call = Context.current().withCancellation();
    call.run(() ->
        JobsGrpc.newStub(channel)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(token("good")))
            .claim(claim("s1"), new Ignored()));
    claiming.await();

    call.cancel(null);
    Thread.sleep(100); // The cancel reaches the server.
    gone.countDown();

    verify(jobs, timeout(5000)).release(JOB, Duration.ZERO);
  }

  private static final class Ignored implements StreamObserver<Assignment> {
    @Override
    public void onNext(Assignment value) {}

    @Override
    public void onError(Throwable t) {}

    @Override
    public void onCompleted() {}
  }

  @Test
  void reportsGoToTheLeasedJob() {
    when(jobs.uploads(JOB, List.of(new JobSource.Blob(0, 5, "ab"))))
        .thenReturn(List.of(new Upload(URI.create("https://s3.test/k"), Map.of("x-amz-a", "b"))));
    var good = stub("good");

    good.heartbeat(LEASE);
    var uploads =
        good.uploads(
            UploadsRequest.newBuilder()
                .setLease(LEASE)
                .addBlobs(Blob.newBuilder().setIndex(0).setSize(5).setSha256Hex("ab"))
                .build());
    good.complete(CompleteRequest.newBuilder().setLease(LEASE).setResultJson("{\"n\": 1}").build());
    good.release(ReleaseRequest.newBuilder().setLease(LEASE).setDelayMs(1000).build());

    verify(jobs).heartbeat(JOB);
    assertThat(uploads.getUploads(0).getUrl()).isEqualTo("https://s3.test/k");
    assertThat(uploads.getUploads(0).getHeadersMap()).containsEntry("x-amz-a", "b");
    verify(jobs).complete(JOB, WireJson.MAPPER.readTree("{\"n\": 1}"));
    verify(jobs).release(JOB, Duration.ofSeconds(1));
  }

  @Test
  void aLostLeaseIsFailedPrecondition() {
    when(jobs.leased(7, 2, "gcp:")).thenThrow(new StaleLeaseException(7, 2));

    assertThat(code(() -> stub("good").heartbeat(LEASE)))
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  @Test
  void badArgumentsAreInvalid() {
    var good = stub("good");
    var badDelay = ReleaseRequest.newBuilder().setLease(LEASE).setDelayMs(-1).build();
    var badJson = CompleteRequest.newBuilder().setLease(LEASE).setResultJson("{").build();

    assertThat(code(() -> good.release(badDelay))).isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(code(() -> good.complete(badJson))).isEqualTo(Status.Code.INVALID_ARGUMENT);
  }
}
