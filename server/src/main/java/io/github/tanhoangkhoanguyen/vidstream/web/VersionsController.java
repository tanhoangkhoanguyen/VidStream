package io.github.tanhoangkhoanguyen.vidstream.web;

import static io.github.tanhoangkhoanguyen.vidstream.web.PagesController.requireMember;

import io.github.tanhoangkhoanguyen.vidstream.version.Versions;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Members make and download a dataset's versions (#132, #133); others get 404. */
@Controller
@Profile("web")
class VersionsController {

  private static final MediaType JSONL = MediaType.parseMediaType("application/x-ndjson");

  private final Versions versions;

  VersionsController(Versions versions) {
    this.versions = versions;
  }

  @PostMapping("/datasets/{name}/versions")
  String create(@PathVariable String name, Authentication auth, RedirectAttributes flash) {
    requireMember(name, auth);
    flash.addFlashAttribute(
        "notice", "Version " + versions.create(name, auth.getName()) + " made.");
    return "redirect:/datasets/{name}";
  }

  /** Gunzipped while sent: one version's gzipped bytes in memory, never the whole file. */
  @GetMapping("/datasets/{name}/versions/{version}/data.jsonl")
  ResponseEntity<InputStreamResource> data(
      @PathVariable String name, @PathVariable int version, Authentication auth)
      throws IOException {
    requireMember(name, auth);
    var data = versions.data(name, version);
    if (data.isEmpty()) return ResponseEntity.notFound().build();
    return ResponseEntity.ok()
        .headers(attachment(name + "-v" + version + ".jsonl"))
        .contentType(JSONL)
        .contentLength(data.get().size())
        .body(
            new InputStreamResource(
                new GZIPInputStream(new ByteArrayInputStream(data.get().gzipped()))));
  }

  @GetMapping("/datasets/{name}/versions/{version}/manifest.json")
  ResponseEntity<String> manifest(
      @PathVariable String name, @PathVariable int version, Authentication auth) {
    requireMember(name, auth);
    return versions
        .manifest(name, version)
        .map(m ->
            ResponseEntity.ok()
                .headers(attachment(name + "-v" + version + "-manifest.json"))
                .contentType(MediaType.APPLICATION_JSON)
                .body(m))
        .orElse(ResponseEntity.notFound().build());
  }

  private static HttpHeaders attachment(String filename) {
    var headers = new HttpHeaders();
    headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
    return headers;
  }
}
