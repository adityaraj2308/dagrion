package io.dagrion;

/** Delivery boundary: implementations must never log reset or verification links. */
public interface AccountMail {
  boolean configured();
  void send(String recipient, String subject, String text);
}
