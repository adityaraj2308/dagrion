package io.dagrion;

import java.util.Locale;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;

/** Syntax is checked here; only a verification link proves mailbox ownership. */
final class AccountEmail {
  private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
  private record Address(@Email String value) {}
  private AccountEmail() {}
  static String normalize(String value) {
    if (value == null) throw new IllegalArgumentException("A valid email address is required");
    String email = value.strip().toLowerCase(Locale.ROOT);
    int at = email.lastIndexOf('@');
    if (email.length() > 254 || at < 1 || !email.substring(at + 1).contains(".")
        || !VALIDATOR.validate(new Address(email)).isEmpty())
      throw new IllegalArgumentException("A valid email address is required");
    return email;
  }
}
