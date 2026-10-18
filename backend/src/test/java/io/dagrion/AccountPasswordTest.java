package io.dagrion;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
class AccountPasswordTest {
  @Test void bcryptLimitIsBytesNotOnlyCharacters() {
    assertThrows(IllegalArgumentException.class,()->AccountService.validatePassword("a".repeat(9)));
    assertDoesNotThrow(()->AccountService.validatePassword("a".repeat(10)));
    assertDoesNotThrow(()->AccountService.validatePassword("a".repeat(72)));
    assertThrows(IllegalArgumentException.class,()->AccountService.validatePassword("a".repeat(73)));
    assertThrows(IllegalArgumentException.class,()->AccountService.validatePassword("界".repeat(25)));
    assertThrows(IllegalArgumentException.class,()->AccountService.validatePassword("short"));
  }
  @Test void fullNamesAreUnicodeSafeTrimmedAndRequired() {
    assertEquals("Aditya Raj",AccountService.validateFullName("  Aditya Raj  "));
    assertEquals("李 明",AccountService.validateFullName("\u2003李 明\u2003"));
    assertEquals("Cher",AccountService.validateFullName("Cher"));
    assertThrows(IllegalArgumentException.class,()->AccountService.validateFullName(" "));
    assertThrows(IllegalArgumentException.class,()->AccountService.validateFullName(null));
    assertThrows(IllegalArgumentException.class,()->AccountService.validateFullName("a".repeat(121)));
  }
}

