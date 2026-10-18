package io.dagrion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class ResourceSettings {
  final JdbcTemplate db;
  final Access access;
  public ResourceSettings(JdbcTemplate db,Access access) {this.db=db;this.access=access;}
  public record Project(@NotBlank @Size(max=120) String name, boolean archived) {}
  public record Archive(boolean archived) {}
  public record Confirmation(@NotBlank @Size(max=254) String confirmation) {}
  @PatchMapping("/projects/{id}") @Transactional
  public void project(@PathVariable UUID id,@Valid @RequestBody Project request) {
    access.owner(id);
    db.queryForObject("select id from project where id=? for update",UUID.class,id);
    if(request.archived()) access.activeProject(id);
    db.update("update project set name=?,archived_at=case when ? then coalesce(archived_at,clock_timestamp()) else null end where id=?",request.name(),request.archived(),id);
    if(request.archived()) db.update("update workflow_schedule set enabled=false where project_id=?",id);
  }
  @PatchMapping("/versions/{id}") @Transactional
  public void version(@PathVariable UUID id,@RequestBody Archive request) {
    UUID project=db.queryForObject("select d.project_id from workflow_version v join workflow_definition d on d.id=v.definition_id where v.id=?",UUID.class,id);
    access.owner(project);
    access.activeProject(project);
    db.update("update workflow_version set archived_at=case when ? then coalesce(archived_at,clock_timestamp()) else null end where id=?",request.archived(),id);
  }
  @PatchMapping("/definitions/{id}") @Transactional
  public void renameDefinition(@PathVariable UUID id,@Valid @RequestBody Model.Named request) {
    access.activeDefinition(id);
    db.update("update workflow_definition set name=? where id=?",request.name().strip(),id);
  }
  static void requireDelete(Confirmation request) {
    if (!"DELETE".equals(request.confirmation()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Type DELETE to confirm permanent deletion");
  }
  @DeleteMapping("/definitions/{id}") @Transactional
  public void deleteDefinition(@PathVariable UUID id,@Valid @RequestBody Confirmation request) {
    access.activeDefinition(id); requireDelete(request);
    db.queryForObject("select id from workflow_definition where id=? for update",UUID.class,id);
    if (db.queryForObject("select count(*) from workflow_version where definition_id=?",Integer.class,id)>0)
      throw new ResponseStatusException(HttpStatus.CONFLICT,"This definition still has published versions. Delete unused versions first; archive versions with history.");
    db.update("delete from workflow_definition where id=?",id);
  }
  @DeleteMapping("/versions/{id}") @Transactional
  public void deleteVersion(@PathVariable UUID id,@Valid @RequestBody Confirmation request) {
    UUID definition=db.queryForObject("select definition_id from workflow_version where id=?",UUID.class,id);
    access.activeDefinition(definition); requireDelete(request);
    // Match publication's definition lock, then exclude concurrent FK references.
    db.queryForObject("select id from workflow_definition where id=? for update",UUID.class,definition);
    db.queryForObject("select id from workflow_version where id=? for update",UUID.class,id);
    if (db.queryForObject("select count(*) from workflow_run where version_id=?",Integer.class,id)>0)
      throw new ResponseStatusException(HttpStatus.CONFLICT,"This version cannot be deleted because existing runs reference it. Archive it instead.");
    if (db.queryForObject("select count(*) from workflow_schedule where version_id=?",Integer.class,id)>0)
      throw new ResponseStatusException(HttpStatus.CONFLICT,"This version cannot be deleted because schedules reference it. Archive it instead.");
    db.update("delete from dependency where version_id=?",id);
    db.update("delete from task_definition where version_id=?",id);
    db.update("delete from workflow_version where id=?",id);
  }
  @DeleteMapping("/projects/{id}") @Transactional
  public void delete(@PathVariable UUID id,@Valid @RequestBody Confirmation request) {
    access.owner(id);
    db.queryForObject("select name from project where id=? for update",String.class,id);
    if(!"DELETE".equals(request.confirmation())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Type DELETE to confirm permanent deletion");
    purge(id);
  }
  void purge(UUID id) {
    // Lock the project first: concurrent child inserts need a conflicting FK key-share lock.
    db.queryForObject("select id from project where id=? for update",UUID.class,id);
    if(db.queryForObject("select count(*) from workflow_run where project_id=? and status='RUNNING'",Integer.class,id)>0)
      throw new ResponseStatusException(HttpStatus.CONFLICT,"Cancel or finish active workflows before deleting this project");
    db.update("delete from workflow_schedule where project_id=?",id);
    db.update("delete from idempotency_key where project_id=?",id);
    db.update("delete from schedule_queue where run_id in(select id from workflow_run where project_id=?)",id);
    db.update("delete from outbox where message_key in(select t.id::text from task_run t join workflow_run r on r.id=t.run_id where r.project_id=?)",id);
    db.update("update task_run set current_attempt=null where run_id in(select id from workflow_run where project_id=?)",id);
    db.update("delete from task_event where task_run_id in(select t.id from task_run t join workflow_run r on r.id=t.run_id where r.project_id=?)",id);
    db.update("delete from task_attempt where task_run_id in(select t.id from task_run t join workflow_run r on r.id=t.run_id where r.project_id=?)",id);
    db.update("delete from task_run where run_id in(select id from workflow_run where project_id=?)",id);
    db.update("update workflow_run set parent_run_id=null where parent_run_id in(select id from workflow_run where project_id=?)",id);
    db.update("delete from workflow_run where project_id=?",id);
    db.update("delete from dependency where version_id in(select v.id from workflow_version v join workflow_definition d on d.id=v.definition_id where d.project_id=?)",id);
    db.update("delete from task_definition where version_id in(select v.id from workflow_version v join workflow_definition d on d.id=v.definition_id where d.project_id=?)",id);
    db.update("delete from workflow_version where definition_id in(select id from workflow_definition where project_id=?)",id);
    db.update("delete from workflow_definition where project_id=?",id);
    db.update("delete from api_key where project_id=?",id);
    db.update("delete from project where id=?",id);
  }
  @DeleteMapping("/account") @Transactional
  public void account(@Valid @RequestBody Confirmation request) {
    UUID user=access.user();
    db.queryForObject("select email from app_user where id=? for update",String.class,user);
    if(!"DELETE".equals(request.confirmation())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Type DELETE to confirm permanent deletion");
    for(UUID project:db.queryForList("select id from project where owner_id=? order by id for update",UUID.class,user)) purge(project);
    db.update("delete from app_user where id=?",user);
  }
}
