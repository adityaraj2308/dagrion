package io.dagrion;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class SubmissionLimits {
  final Environment env; final Json json;
  public SubmissionLimits(Environment env,Json json){this.env=env;this.json=json;}
  int limit(String key,int ceiling){return Math.max(1,Math.min(ceiling,env.getProperty(key,Integer.class,ceiling)));}
  public void version(Model.VersionRequest request) {
    if(request.tasks().size()>limit("MAX_DAG_TASKS",200)) throw new IllegalArgumentException("Task count exceeds configured limit");
    if(json.write(request).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>limit("MAX_DAG_BYTES",120000)) throw new IllegalArgumentException("DAG exceeds configured size limit");
  }
  public void input(Object input) {
    if(json.write(input).getBytes(java.nio.charset.StandardCharsets.UTF_8).length>limit("MAX_INPUT_BYTES",65536)) throw new IllegalArgumentException("Input exceeds configured size limit");
  }
  public void start(Model.StartRequest request) {
    input(request.input());
    if(request.concurrency()>limit("MAX_RUN_CONCURRENCY",1000) || request.timeout()>limit("MAX_RUN_TIMEOUT_SECONDS",604800)) throw new IllegalArgumentException("Concurrency or timeout exceeds configured limit");
  }
}
