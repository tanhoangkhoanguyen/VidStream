package io.github.tanhoangkhoanguyen.vidstream.worker;

import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ClaimRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.CompleteRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.FailRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobType;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobsGrpc;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Lease;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ReleaseRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsRequest;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Job;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Type;
import io.github.tanhoangkhoanguyen.vidstream.queue.StaleLeaseException;
import io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore.Upload;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.TlsChannelCredentials;
import io.grpc.stub.MetadataUtils;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The server's job protocol (jobs.proto), with a worker token: how every worker reaches the queue.
 */
@Component
@Profile("worker")
public class GrpcJobSource implements JobSource, AutoCloseable {

  /** While a claim waits: the server allows a ping every 30 s at most (docs/spikes/grpc.md). */
  static final Duration KEEPALIVE = Duration.ofMinutes(1);

  /** A report gets no answer within this: the worker retries it, or the lease runs out. */
  static final Duration REPORT_DEADLINE = Duration.ofSeconds(30);

  private final ManagedChannel channel;
  private final JobsGrpc.JobsBlockingStub jobs;

  @Autowired
  GrpcJobSource(WorkerProperties props) {
    this(
        Objects.requireNonNull(props.server(), "vidstream.worker.server is not set"),
        Objects.requireNonNull(props.token(), "vidstream.worker.token is not set"));
  }

  /**
   * @param server {@code https://<domain>} (TLS), or {@code http://host:port} (plain, local only)
   */
  public GrpcJobSource(URI server, String token) {
    boolean tls =
        switch (server.getScheme()) {
          case "https" -> true;
          case "http" -> false;
          default -> throw new IllegalArgumentException("worker server must be http(s): " + server);
        };
    int port = server.getPort() != -1 ? server.getPort() : tls ? 443 : 80;
    this.channel =
        Grpc.newChannelBuilderForAddress(
                server.getHost(),
                port,
                tls ? TlsChannelCredentials.create() : InsecureChannelCredentials.create())
            .keepAliveTime(KEEPALIVE.toSeconds(), TimeUnit.SECONDS)
            .build();
    var metadata = new Metadata();
    metadata.put(
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    this.jobs =
        JobsGrpc.newBlockingStub(channel)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
  }

  /**
   * Waits for a job with no deadline; an interrupt cancels the wait, and the server gives back a
   * job it claimed meanwhile. {@code worker} is the slot name; the server prefixes the token's. The
   * job's payload is the server's: not sent.
   */
  @Override
  public Optional<Assignment> claim(String worker, Set<Type> types) {
    var request = ClaimRequest.newBuilder().setSlot(worker);
    types.forEach(t -> request.addTypes(JobType.valueOf(t.name())));
    var stream = jobs.claim(request.build());
    if (!stream.hasNext()) return Optional.empty();
    var a = stream.next();
    var job =
        new Job(
            a.getLease().getJobId(),
            Type.valueOf(a.getType().name()),
            a.getDatasetId(),
            a.hasVideoId() ? a.getVideoId() : null,
            null,
            a.getLease().getLeaseVersion());
    return Optional.of(new Assignment(job, WireJson.MAPPER.readTree(a.getWorkJson())));
  }

  @Override
  public void heartbeat(Job job) {
    report(job, s -> s.heartbeat(lease(job)));
  }

  @Override
  public List<Upload> uploads(Job job, List<Blob> blobs) {
    var request = UploadsRequest.newBuilder().setLease(lease(job));
    for (var blob : blobs) {
      request.addBlobs(
          io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Blob.newBuilder()
              .setIndex(blob.index())
              .setSize(blob.size())
              .setSha256Hex(blob.sha256()));
    }
    return report(job, s -> s.uploads(request.build())).getUploadsList().stream()
        .map(u -> new Upload(URI.create(u.getUrl()), u.getHeadersMap()))
        .toList();
  }

  @Override
  public void complete(Job job, JsonNode result) {
    var request =
        CompleteRequest.newBuilder()
            .setLease(lease(job))
            .setResultJson(WireJson.MAPPER.writeValueAsString(result));
    report(job, s -> s.complete(request.build()));
  }

  @Override
  public void fail(Job job, String error) {
    report(job, s -> s.fail(FailRequest.newBuilder().setLease(lease(job)).setError(error).build()));
  }

  @Override
  public void release(Job job, Duration delay) {
    var request = ReleaseRequest.newBuilder().setLease(lease(job)).setDelayMs(delay.toMillis());
    report(job, s -> s.release(request.build()));
  }

  @Override
  public void close() {
    channel.shutdownNow();
  }

  private static Lease lease(Job job) {
    return Lease.newBuilder().setJobId(job.id()).setLeaseVersion(job.leaseVersion()).build();
  }

  /** A report on the job's lease; FAILED_PRECONDITION means it is lost. */
  private <T> T report(Job job, Function<JobsGrpc.JobsBlockingStub, T> call) {
    try {
      return call.apply(jobs.withDeadlineAfter(REPORT_DEADLINE.toMillis(), TimeUnit.MILLISECONDS));
    } catch (StatusRuntimeException e) {
      if (e.getStatus().getCode() == Status.Code.FAILED_PRECONDITION)
        throw new StaleLeaseException(job.id(), job.leaseVersion());
      throw e;
    }
  }
}
