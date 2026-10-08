package io.dagrion;

import java.util.*;

public enum TaskState {
  PENDING,
  READY,
  DISPATCHED,
  RUNNING,
  SUCCEEDED,
  FAILED,
  RETRY_WAIT,
  TIMED_OUT,
  CANCELLED,
  DEAD_LETTERED;

  public boolean terminal() {
    return this == SUCCEEDED || this == CANCELLED || this == DEAD_LETTERED;
  }

  public void require(TaskState next) {
    boolean legal =
        switch (this) {
          case PENDING -> next == READY || next == CANCELLED;
          case READY -> next == DISPATCHED || next == CANCELLED;
          case DISPATCHED -> next == RUNNING || next == TIMED_OUT || next == CANCELLED;
          case RUNNING ->
              next == SUCCEEDED || next == FAILED || next == TIMED_OUT || next == CANCELLED;
          case FAILED, TIMED_OUT ->
              next == RETRY_WAIT || next == DEAD_LETTERED || next == CANCELLED;
          case RETRY_WAIT -> next == READY || next == CANCELLED;
          default -> false;
        };
    if (!legal) throw new IllegalStateException("Illegal task transition: " + this + " -> " + next);
  }
}
