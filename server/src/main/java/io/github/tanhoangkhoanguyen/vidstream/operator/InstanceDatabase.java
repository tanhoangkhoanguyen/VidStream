package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Each instance's Postgres role and database, made as the superuser. Its password is put back on
 * each reconcile. Kept when the {@link Dataset} is deleted: it holds the annotators' labels.
 */
@Component
@Profile("operator")
class InstanceDatabase {

  private final JdbcClient jdbc;
  private final InstanceSecrets secrets;

  InstanceDatabase(JdbcClient jdbc, InstanceSecrets secrets) {
    this.jdbc = jdbc;
    this.secrets = secrets;
  }

  void ensure(String dataset) {
    // DDL takes no parameters. A Kubernetes name has no quotes; the password is hex.
    var name = Dataset.instanceName(dataset);
    var id = '"' + name + '"';
    var password = "'" + secrets.dbPassword(dataset) + "'";
    jdbc.sql(
            (exists("pg_roles", "rolname", name) ? "ALTER" : "CREATE")
                + " ROLE "
                + id
                + " LOGIN PASSWORD "
                + password)
        .update();
    if (!exists("pg_database", "datname", name))
      jdbc.sql("CREATE DATABASE " + id + " OWNER " + id).update();
  }

  private boolean exists(String catalog, String column, String name) {
    return jdbc.sql("SELECT EXISTS (SELECT FROM " + catalog + " WHERE " + column + " = ?)")
        .param(name)
        .query(Boolean.class)
        .single();
  }
}
