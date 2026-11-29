package io.github.tanhoangkhoanguyen.vidstream.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.SortedSet;
import java.util.TreeSet;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/** One {@code DATASET_<name>} authority per dataset the user may enter, granted at sign-in. */
public final class DatasetAuthorities {

  private static final String PREFIX = "DATASET_";
  private static final SecurityContextRepository SESSIONS =
      new HttpSessionSecurityContextRepository();

  private DatasetAuthorities() {}

  public static GrantedAuthority of(String dataset) {
    return new SimpleGrantedAuthority(PREFIX + dataset);
  }

  /**
   * Grants a dataset the user just created for the rest of the session: its pages and Label Studio
   * open, and a token refresh keeps the membership (it stores the session's datasets).
   */
  public static void grant(
      String dataset,
      OAuth2AuthenticationToken auth,
      HttpServletRequest request,
      HttpServletResponse response) {
    var authorities = new ArrayList<GrantedAuthority>(auth.getAuthorities());
    authorities.add(of(dataset));
    var granted =
        new OAuth2AuthenticationToken(
            auth.getPrincipal(), authorities, auth.getAuthorizedClientRegistrationId());
    granted.setDetails(auth.getDetails());
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(granted);
    SecurityContextHolder.setContext(context);
    SESSIONS.saveContext(context, request, response);
  }

  /** Dataset names, sorted. */
  public static SortedSet<String> names(Authentication auth) {
    var names = new TreeSet<String>();
    for (var a : auth.getAuthorities()) {
      var authority = a.getAuthority();
      if (authority != null && authority.startsWith(PREFIX))
        names.add(authority.substring(PREFIX.length()));
    }
    return names;
  }
}
