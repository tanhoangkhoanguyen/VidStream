package io.github.tanhoangkhoanguyen.vidstream.dispatch;

import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.Optional;
import java.util.concurrent.Executors;
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerExecutorProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.grpc.server.GlobalServerInterceptor;

/** The gRPC server's worker token check and threads. */
@Configuration
@Profile("web")
class WorkerGrpcConfig {

  /** The calling worker's name, from its token. */
  static final Context.Key<String> WORKER = Context.key("worker");

  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

  private static final String BEARER = "Bearer ";

  /** Every call, health included, needs a worker token. */
  @Bean
  @GlobalServerInterceptor
  ServerInterceptor workerTokenCheck(WorkerTokens tokens) {
    return new ServerInterceptor() {
      @Override
      public <Q, R> ServerCall.Listener<Q> interceptCall(
          ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
        var header = headers.get(AUTHORIZATION);
        var name =
            header != null && header.startsWith(BEARER)
                ? tokens.authenticate(header.substring(BEARER.length()))
                : Optional.<String>empty();
        if (name.isEmpty()) {
          call.close(Status.UNAUTHENTICATED.withDescription("worker token"), new Metadata());
          return new ServerCall.Listener<>() {};
        }
        return Contexts.interceptCall(
            Context.current().withValue(WORKER, name.get()), call, headers, next);
      }
    };
  }

  /** A claim waits for a job: on a virtual thread, an idle slot costs no platform thread. */
  @Bean
  GrpcServerExecutorProvider virtualThreads() {
    var executor = Executors.newVirtualThreadPerTaskExecutor();
    return () -> executor;
  }
}
