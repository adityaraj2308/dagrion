package io.dagrion;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class Access {
  final JdbcTemplate db;

  public Access(JdbcTemplate db) {
    this.db = db;
  }

  public Security.Identity identity() {
    return (Security.Identity)
        SecurityContextHolder.getContext().getAuthentication().getPrincipal();
  }

  public UUID user() {
    var id = identity();
    if (id.userId() == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return id.userId();
  }

  public void worker() {
    if (!identity().worker()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
  }

  public void project(UUID project) {
    var id = identity();
    if (project.equals(id.projectId())) return;
    if (id.userId() == null
        || db.queryForObject(
                "select count(*) from project where id=? and owner_id=?",
                Integer.class,
                project,
                id.userId())
            != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  public void definition(UUID id) {
    project(
        db.queryForObject("select project_id from workflow_definition where id=?", UUID.class, id));
  }

  public void run(UUID id) {
    project(db.queryForObject("select project_id from workflow_run where id=?", UUID.class, id));
  }

  public void owner(UUID project) {
    UUID user = user();
    if (db.queryForObject(
            "select count(*) from project where id=? and owner_id=?", Integer.class, project, user)
        != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }
}
