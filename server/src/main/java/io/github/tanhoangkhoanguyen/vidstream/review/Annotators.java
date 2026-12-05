package io.github.tanhoangkhoanguyen.vidstream.review;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.User;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Label Studio's users to VidStream's: the gate signs members in as their Box login. */
@Component
@Profile("web")
class Annotators {

  private final JdbcClient jdbc;

  Annotators(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Label Studio user ID to VidStream's, for the users VidStream knows. One query. */
  Map<Long, Long> of(LabelStudioClient ls) {
    var byEmail =
        ls.users().stream()
            .collect(
                Collectors.toMap(u -> u.email().toLowerCase(Locale.ROOT), User::id, (a, b) -> a));
    var ids = new HashMap<Long, Long>();
    jdbc.sql("SELECT id, lower(login) FROM users WHERE lower(login) = ANY(?)")
        .param(byEmail.keySet().toArray(String[]::new))
        .query(rs -> {
          ids.put(byEmail.get(rs.getString(2)), rs.getLong(1));
        });
    return ids;
  }
}
