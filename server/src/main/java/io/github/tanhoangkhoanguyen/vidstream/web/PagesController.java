package io.github.tanhoangkhoanguyen.vidstream.web;

import io.github.tanhoangkhoanguyen.vidstream.auth.DatasetAuthorities;
import io.github.tanhoangkhoanguyen.vidstream.config.VidStreamProperties;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetCreation;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetRefusedException;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetSpec;
import io.github.tanhoangkhoanguyen.vidstream.dataset.PausedDatasets;
import io.github.tanhoangkhoanguyen.vidstream.review.LabelingProgress;
import io.github.tanhoangkhoanguyen.vidstream.review.Merges;
import io.github.tanhoangkhoanguyen.vidstream.version.Versions;
import io.github.tanhoangkhoanguyen.vidstream.video.FailedVideos;
import io.github.tanhoangkhoanguyen.vidstream.video.VideoCounts;
import io.github.tanhoangkhoanguyen.vidstream.video.VideoScan;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.annotation.RegisteredOAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Pages show only the datasets granted at sign-in; any other dataset does not exist (404). */
@Controller
@Profile("web")
class PagesController {

  private final String domain;
  private final VideoScan scan;
  private final VideoCounts counts;
  private final FailedVideos failed;
  private final PausedDatasets paused;
  private final DatasetCreation creation;
  private final Merges merges;
  private final LabelingProgress progress;
  private final Versions versions;

  PagesController(
      VidStreamProperties props,
      VideoScan scan,
      VideoCounts counts,
      FailedVideos failed,
      PausedDatasets paused,
      DatasetCreation creation,
      Merges merges,
      LabelingProgress progress,
      Versions versions) {
    this.domain = Objects.requireNonNull(props.domain(), "vidstream.domain is not set");
    this.scan = scan;
    this.counts = counts;
    this.failed = failed;
    this.paused = paused;
    this.creation = creation;
    this.merges = merges;
    this.progress = progress;
    this.versions = versions;
  }

  @GetMapping("/")
  String home(Authentication auth, Model model) {
    model.addAttribute("datasets", DatasetAuthorities.names(auth));
    model.addAttribute("domain", domain);
    return "home";
  }

  @GetMapping("/datasets/{name}")
  String dataset(@PathVariable String name, Authentication auth, Model model) {
    requireMember(name, auth);
    model.addAttribute("name", name);
    model.addAttribute("labelStudio", "https://" + name + "." + domain + "/");
    model.addAttribute("videos", counts.byStatus(name));
    model.addAttribute("paused", paused.isPaused(name));
    model.addAttribute("merges", merges.list(name));
    model.addAttribute("progress", progress.of(name));
    model.addAttribute("versions", versions.list(name));
    return "dataset";
  }

  /** Default clip settings (#168). Refused: back home with the reason. */
  @PostMapping("/datasets")
  String create(
      @RequestParam String name,
      @RequestParam String boxFolderId,
      @RegisteredOAuth2AuthorizedClient OAuth2AuthorizedClient box,
      OAuth2AuthenticationToken auth,
      HttpServletRequest request,
      HttpServletResponse response,
      RedirectAttributes flash) {
    try {
      var spec = DatasetSpec.withDefaults(name.strip(), boxFolderId.strip());
      creation.create(spec, auth.getName(), box.getAccessToken().getTokenValue());
      DatasetAuthorities.grant(spec.name(), auth, request, response);
      flash.addAttribute("name", spec.name());
    } catch (IllegalArgumentException | DatasetRefusedException e) {
      flash.addFlashAttribute("notice", e.getMessage());
      return "redirect:/";
    }
    flash.addFlashAttribute("notice", "Dataset created: scan the Box folder to find its videos.");
    return "redirect:/datasets/{name}";
  }

  @PostMapping("/datasets/{name}/scan")
  String scan(@PathVariable String name, Authentication auth, RedirectAttributes flash) {
    requireMember(name, auth);
    flash.addFlashAttribute(
        "notice",
        scan.start(name)
            ? "Scan started: new videos appear within minutes."
            : "No scan started: one is already running, or the dataset is no longer active.");
    return "redirect:/datasets/{name}";
  }

  @PostMapping("/datasets/{name}/retry-failed")
  String retryFailed(@PathVariable String name, Authentication auth, RedirectAttributes flash) {
    requireMember(name, auth);
    flash.addFlashAttribute("notice", "Failed videos retried: " + failed.retry(name) + ".");
    return "redirect:/datasets/{name}";
  }

  /** Refused: the reason, for the member. */
  @PostMapping("/datasets/{name}/merges")
  String merge(
      @PathVariable String name,
      @RequestParam Merges.Kind kind,
      @RequestParam String tasks,
      Authentication auth,
      RedirectAttributes flash) {
    requireMember(name, auth);
    try {
      merges.create(name, kind, taskIds(tasks), auth.getName());
      flash.addFlashAttribute("notice", "Merged.");
    } catch (IllegalArgumentException e) {
      flash.addFlashAttribute("notice", e.getMessage());
    }
    return "redirect:/datasets/{name}";
  }

  @PostMapping("/datasets/{name}/merges/{id}/delete")
  String deleteMerge(
      @PathVariable String name,
      @PathVariable long id,
      Authentication auth,
      RedirectAttributes flash) {
    requireMember(name, auth);
    flash.addFlashAttribute(
        "notice", merges.delete(name, id) ? "Merge deleted." : "No such merge.");
    return "redirect:/datasets/{name}";
  }

  /** "12, 15 #40": as Label Studio shows them, with or without its #. */
  static List<Long> taskIds(String text) {
    var ids = new ArrayList<Long>();
    for (var id : text.split("[\\s,#]+")) {
      if (id.isEmpty()) continue;
      try {
        ids.add(Long.parseLong(id));
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("Not a task ID: " + id + ".");
      }
    }
    return ids;
  }

  static void requireMember(String dataset, Authentication auth) {
    if (!DatasetAuthorities.names(auth).contains(dataset))
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }
}
