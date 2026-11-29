package io.github.tanhoangkhoanguyen.vidstream.web;

import io.github.tanhoangkhoanguyen.vidstream.auth.DatasetAuthorities;
import io.github.tanhoangkhoanguyen.vidstream.config.VidStreamProperties;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetCreation;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetRefusedException;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetSpec;
import io.github.tanhoangkhoanguyen.vidstream.dataset.PausedDatasets;
import io.github.tanhoangkhoanguyen.vidstream.video.VideoCounts;
import io.github.tanhoangkhoanguyen.vidstream.video.VideoScan;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
  private final PausedDatasets paused;
  private final DatasetCreation creation;

  PagesController(
      VidStreamProperties props,
      VideoScan scan,
      VideoCounts counts,
      PausedDatasets paused,
      DatasetCreation creation) {
    this.domain = Objects.requireNonNull(props.domain(), "vidstream.domain is not set");
    this.scan = scan;
    this.counts = counts;
    this.paused = paused;
    this.creation = creation;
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

  private static void requireMember(String dataset, Authentication auth) {
    if (!DatasetAuthorities.names(auth).contains(dataset))
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }
}
