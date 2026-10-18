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
    var auth=SecurityContextHolder.getContext().getAuthentication();
    if(auth==null || !(auth.getPrincipal() instanceof Security.Identity id))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    return id;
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

  /** Call within the mutation transaction; the shared lock serializes against archive/restore. */
  public void activeProject(UUID project) {
    project(project);
    if (db.queryForObject("select archived_at is not null from project where id=? for share",Boolean.class,project))
      throw new ResponseStatusException(HttpStatus.CONFLICT,"Archived projects are read-only. Restore the project before creating new resources.");
  }

  public void activeDefinition(UUID id) {
    activeProject(db.queryForObject("select project_id from workflow_definition where id=?",UUID.class,id));
  }

  public void activeRun(UUID id) {
    activeProject(db.queryForObject("select project_id from workflow_run where id=?",UUID.class,id));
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
