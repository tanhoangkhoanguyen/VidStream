package io.github.tanhoangkhoanguyen.vidstream.periodic;

import io.github.tanhoangkhoanguyen.vidstream.auth.TokenVault;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationReconcile;
import io.github.tanhoangkhoanguyen.vidstream.video.ClipRetention;
import io.github.tanhoangkhoanguyen.vidstream.video.OrphanClips;
import io.github.tanhoangkhoanguyen.vidstream.video.VideoScan;
import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The web's periodic work, each run on one replica: every replica's timer fires (a timer sleeps, no
 * thread waits), and only the one that claims the run does it.
 */
@Component
@Profile("web")
class Periodic {

  private static final Duration TEN_MINUTES = Duration.ofMinutes(10);
  private static final Duration HOUR = Duration.ofHours(1);
  private static final Duration DAY = Duration.ofDays(1);
  private static final String ZONE = "America/New_York";

  private final Schedules schedules;
  private final VideoScan scan;
  private final TokenVault tokens;
  private final ClipRetention retention;
  private final OrphanClips orphans;
  private final AnnotationReconcile reconcile;

  Periodic(
      Schedules schedules,
      VideoScan scan,
      TokenVault tokens,
      ClipRetention retention,
      OrphanClips orphans,
      AnnotationReconcile reconcile) {
    this.schedules = schedules;
    this.scan = scan;
    this.tokens = tokens;
    this.retention = retention;
    this.orphans = orphans;
    this.reconcile = reconcile;
  }

  @Scheduled(cron = "0 0 3 * * *", zone = ZONE)
  void scanDatasets() {
    if (schedules.claim("scan-datasets", DAY)) scan.scanActive();
  }

  @Scheduled(cron = "0 0 4 * * *", zone = ZONE)
  void refreshIdleTokens() {
    if (schedules.claim("refresh-idle-tokens", DAY)) tokens.refreshIdle();
  }

  /** Frees finished videos' clips first, so the sweep deletes their objects in the same run. */
  @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT10M")
  void sweepClips() {
    if (schedules.claim("sweep-clips", HOUR)) {
      retention.free();
      orphans.sweep();
    }
  }

  @Scheduled(fixedDelayString = "PT10M", initialDelayString = "PT1M")
  void reconcileAnnotations() {
    if (schedules.claim("reconcile-annotations", TEN_MINUTES)) reconcile.run();
  }
}
