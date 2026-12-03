package io.github.tanhoangkhoanguyen.vidstream.dispatch;

import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Assignment;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ClaimRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.CompleteRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Done;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.FailRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobType;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.JobsGrpc;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Lease;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.ReleaseRequest;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.Upload;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsReply;
import io.github.tanhoangkhoanguyen.vidstream.proto.worker.v1.UploadsRequest;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Job;
import io.github.tanhoangkhoanguyen.vidstream.queue.JobQueue.Type;
import io.github.tanhoangkhoanguyen.vidstream.queue.StaleLeaseException;
import io.github.tanhoangkhoanguyen.vidstream.worker.JobSource.Blob;
import io.github.tanhoangkhoanguyen.vidstream.worker.WireJson;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.EnumSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

/**
 * The worker protocol (jobs.proto) over {@link JobService}. The worker's name comes from its token
 * ({@link WorkerGrpcConfig}); reports take the lease version only, and a token reports only on its
 * own workers' leases.
 */
@Service
@Profile("web")
class JobsGrpcService extends JobsGrpc.JobsImplBase {

  private static final Pattern SLOT = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  /** A release may hold a job back this long at most. */
  static final Duration MAX_RELEASE_DELAY = Duration.ofHours(1);

  private static final Done DONE = Done.getDefaultInstance();

  private final JobService jobs;

  JobsGrpcService(JobService jobs) {
    this.jobs = jobs;
  }

  /** Long polls until a job comes or the worker goes; a job claimed for a gone worker goes back. */
  @Override
  public void claim(ClaimRequest request, StreamObserver<Assignment> out) {
    var stream = (ServerCallStreamObserver<Assignment>) out;
    // Checked between polls; with a handler set, a send after a cancel does not throw.
    stream.setOnCancelHandler(() -> {});
    var types = EnumSet.noneOf(Type.class);
    for (var type : request.getTypesList()) {
      if (type == JobType.JOB_TYPE_UNSPECIFIED || type == JobType.UNRECOGNIZED) {
        out.onError(invalid("unknown job type"));
        return;
      }
      types.add(Type.valueOf(type.name()));
    }
    if (types.isEmpty() || !SLOT.matcher(request.getSlot()).matches()) {
      out.onError(invalid("types required; slot must match " + SLOT));
      return;
    }
    var worker = WorkerGrpcConfig.WORKER.get() + ":" + request.getSlot();
    while (!stream.isCancelled() && !Thread.currentThread().isInterrupted()) {
      var claimed = jobs.claim(worker, types);
      if (claimed.isEmpty()) continue;
      var job = claimed.get().job();
      if (stream.isCancelled()) {
        settle(() -> jobs.release(job, Duration.ZERO));
        return;
      }
      var assignment =
          Assignment.newBuilder()
              .setLease(lease(job))
              .setType(JobType.valueOf(job.type().name()))
              .setDatasetId(job.datasetId())
              .setWorkJson(WireJson.MAPPER.writeValueAsString(claimed.get().work()));
      if (job.videoId() != null) assignment.setVideoId(job.videoId());
      out.onNext(assignment.build());
      out.onCompleted();
      return;
    }
    out.onError(Status.UNAVAILABLE.withDescription("server stopping").asRuntimeException());
  }

  @Override
  public void heartbeat(Lease lease, StreamObserver<Done> out) {
    respond(
        out,
        () -> {
          jobs.heartbeat(leased(lease));
          return DONE;
        });
  }

  @Override
  public void uploads(UploadsRequest request, StreamObserver<UploadsReply> out) {
    respond(
        out,
        () -> {
          var blobs =
              request.getBlobsList().stream()
                  .map(b -> new Blob(b.getIndex(), b.getSize(), b.getSha256Hex()))
                  .toList();
          var reply = UploadsReply.newBuilder();
          for (var upload : jobs.uploads(leased(request.getLease()), blobs)) {
            reply.addUploads(
                Upload.newBuilder()
                    .setUrl(upload.url().toString())
                    .putAllHeaders(upload.headers()));
          }
          return reply.build();
        });
  }

  @Override
  public void complete(CompleteRequest request, StreamObserver<Done> out) {
    respond(
        out,
        () -> {
          var result = WireJson.MAPPER.readTree(request.getResultJson());
          jobs.complete(leased(request.getLease()), result);
          return DONE;
        });
  }

  @Override
  public void fail(FailRequest request, StreamObserver<Done> out) {
    respond(
        out,
        () -> {
          // Cleaned by the queue: URLs removed, length capped.
          var error = request.getError().isEmpty() ? "unknown error" : request.getError();
          jobs.fail(leased(request.getLease()), error);
          return DONE;
        });
  }

  @Override
  public void release(ReleaseRequest request, StreamObserver<Done> out) {
    respond(
        out,
        () -> {
          if (request.getDelayMs() < 0 || request.getDelayMs() > MAX_RELEASE_DELAY.toMillis())
            throw new IllegalArgumentException("delay_ms out of range");
          jobs.release(leased(request.getLease()), Duration.ofMillis(request.getDelayMs()));
          return DONE;
        });
  }

  /**
   * As stored, while this token's worker holds it: nothing about the job is taken from the call.
   */
  private Job leased(Lease lease) {
    return jobs.leased(
        lease.getJobId(), lease.getLeaseVersion(), WorkerGrpcConfig.WORKER.get() + ":");
  }

  private static Lease lease(Job job) {
    return Lease.newBuilder().setJobId(job.id()).setLeaseVersion(job.leaseVersion()).build();
  }

  /** A lost lease is FAILED_PRECONDITION: the worker drops the job. */
  private static <T> void respond(StreamObserver<T> out, Supplier<T> call) {
    T reply;
    try {
      reply = call.get();
    } catch (StaleLeaseException e) {
      out.onError(Status.FAILED_PRECONDITION.withDescription("lease lost").asRuntimeException());
      return;
    } catch (IllegalArgumentException | JacksonException e) {
      out.onError(invalid(e.getMessage()));
      return;
    }
    out.onNext(reply);
    out.onCompleted();
  }

  private static RuntimeException invalid(String message) {
    return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
  }

  /** Another worker may own it by now: nothing to give back. */
  private static void settle(Runnable transition) {
    try {
      transition.run();
    } catch (StaleLeaseException e) {
      // Lost already.
    }
  }
}
