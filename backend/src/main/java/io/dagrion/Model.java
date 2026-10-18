package io.dagrion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

public final class Model {
  private Model() {}

  public record RetryPolicy(
      @Min(1) @Max(20) int maxAttempts,
      @Min(100) @Max(86400000) long initialDelay,
      @DecimalMin("1.0") @DecimalMax("100.0") double multiplier,
      @Min(100) @Max(86400000) long maxDelay,
      @DecimalMin("0.0") @DecimalMax("1.0") Double jitter) {
    public RetryPolicy(int maxAttempts, long initialDelay, double multiplier, long maxDelay) {
      this(maxAttempts, initialDelay, multiplier, maxDelay, 0.2);
    }

    public double jitterFraction() {
      return jitter == null ? 0.2 : jitter;
    }

    public long delay(int attempt) {
      return Math.min(
          maxDelay,
          (long)
              Math.min(
                  Long.MAX_VALUE, initialDelay * Math.pow(multiplier, Math.max(0, attempt - 1))));
    }

    public long delay(int attempt, double random) {
      if (random < 0 || random > 1 || !Double.isFinite(random)) {
        throw new IllegalArgumentException("Random sample must be in [0,1]");
      }
      // Downward jitter keeps every value <= maxDelay; default range is 80%-100%.
      return Math.max(1, (long) (delay(attempt) * (1 - jitterFraction() * random)));
    }
  }

  public record TaskDefinition(
      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,80}") String key,
      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,80}") String type,
      @NotNull @Size(max = 200) List<String> dependsOn,
      @NotNull @Valid RetryPolicy retry,
      @Min(1) @Max(3600) int timeoutSeconds,
      @Min(-100) @Max(100) int priority,
      @Min(0) @Max(86400000) long delayMs) {
    public TaskDefinition(
        String key, String type, List<String> dependsOn, RetryPolicy retry, int timeoutSeconds) {
      this(key, type, dependsOn, retry, timeoutSeconds, 0, 0);
    }
  }

  public record VersionRequest(
      @NotNull @Size(min = 1, max = 200) List<@Valid TaskDefinition> tasks) {}

  public record StartRequest(
      @NotNull UUID versionId,
      @NotNull Map<String, Object> input,
      Instant scheduledAt,
      @Min(1) @Max(604800) Integer timeoutSeconds,
      @Min(1) @Max(1000) Integer maxConcurrency) {
    public StartRequest(UUID versionId, Map<String, Object> input) {
      this(versionId, input, null, null, null);
    }

    public int concurrency() {
      return maxConcurrency == null ? 16 : maxConcurrency;
    }

    public int timeout() {
      return timeoutSeconds == null ? 3600 : timeoutSeconds;
    }
  }

  public record ScheduleRequest(
      @NotNull UUID versionId,
      @NotNull Map<String, Object> input,
      @Min(10) @Max(31536000) int intervalSeconds,
      @NotNull Instant firstFireAt) {}

  public record Named(@NotBlank @Size(max = 120) String name) {}

  public record Registration(
      @NotBlank @Size(max = 120) String fullName,
      @NotBlank @Email @Size(max = 254) String email,
      @NotNull @Size(min = 10, max = 72) String password) { public Registration { email = AccountEmail.normalize(email); } }

  public record Credentials(
      @NotBlank @Email @Size(max = 254) String email,
      @NotNull @Size(min = 10, max = 72) String password) { public Credentials { email = AccountEmail.normalize(email); } }

  public record WorkerRegistration(
      @Pattern(regexp = "[A-Za-z0-9_-]{1,120}") @NotBlank String workerId,
      @NotEmpty @Size(max = 100)
          List<@Pattern(regexp = "[A-Za-z0-9_-]{1,80}") String> supportedTypes,
      @NotNull UUID sessionId) {
    public WorkerRegistration(String workerId, List<String> supportedTypes) {
      this(workerId, supportedTypes, UUID.randomUUID());
    }
  }

  public record Session(@NotNull UUID sessionId) {}

  public record Claim(
      @NotNull UUID attemptId, @NotBlank String workerId, @NotNull UUID sessionId) {}

  public record Result(
      UUID attemptId,
      String workerId,
      boolean success,
      Map<String, Object> output,
      String error,
      UUID sessionId,
      Boolean retryable) {
    public boolean canRetry() {
      return retryable == null || retryable;
    }
  }
}
