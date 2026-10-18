package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.web.server.ResponseStatusException;

class AccountEmailTest {
  @Test void providerOutageDoesNotDiscloseAccountThroughResponseStatus() {
    var db=mock(JdbcTemplate.class); var mail=mock(AccountMail.class);
    when(mail.configured()).thenReturn(true);
    UUID id=UUID.randomUUID(); String email=id+"@example.test";
    when(db.queryForList("select id,email_verified from app_user where email=? for update",email))
        .thenReturn(List.of(Map.of("id",id,"email_verified",false)));
    when(db.queryForObject("select email from app_user where id=?",String.class,id)).thenReturn(email);
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Email delivery unavailable"))
        .when(mail).send(anyString(),anyString(),anyString());
    var accounts=new AccountService(db,mock(PasswordEncoder.class),mock(JwtEncoder.class),mail,new MockEnvironment());
    assertDoesNotThrow(()->accounts.requestEmail(email,"RESET"));
    assertDoesNotThrow(()->accounts.requestEmail("unknown@example.test","RESET"));
    verify(db,times(2)).update("delete from account_token where user_id=? and purpose=?",id,"RESET");
    verify(mail,times(1)).send(anyString(),anyString(),anyString());
  }

  @Test void emailSyntaxIsNormalizedWithoutClaimingOwnership() {
    assertEquals("person@example.test",AccountEmail.normalize("  Person@Example.test  "));
    for(String value:List.of("", "no-at", "a@@example.test", "a@", "a b@example.test", "a@localhost"))
      assertThrows(IllegalArgumentException.class,()->AccountEmail.normalize(value));
    assertThrows(IllegalArgumentException.class,()->AccountEmail.normalize(null));
  }
  @Test void missingMailCannotCreatePasswordAccountsOrDisableVerification() {
    var db=mock(JdbcTemplate.class);var mail=mock(AccountMail.class);
    var accounts=new AccountService(db,mock(PasswordEncoder.class),mock(JwtEncoder.class),mail,
        new MockEnvironment().withProperty("EMAIL_VERIFICATION_REQUIRED","false"));
    assertTrue(accounts.verificationRequired());
    var failure=assertThrows(ResponseStatusException.class,()->accounts.register(new Model.Registration("Test Name","test@example.test","abcdefghij")));
    assertEquals(HttpStatus.SERVICE_UNAVAILABLE,failure.getStatusCode());
    verifyNoInteractions(db);
  }
  @Test void verificationResendUsesTheExistingAuthRateBucket() throws Exception {
    var filter=new Security.AuthFilter(mock(org.springframework.security.oauth2.jwt.JwtDecoder.class),mock(JdbcTemplate.class),"unused","",1200,2);
    for(int i=0;i<3;i++) {
      var request=new org.springframework.mock.web.MockHttpServletRequest("POST","/api/auth/resend-verification");
      request.setRemoteAddr("203.0.113.40");
      var response=new org.springframework.mock.web.MockHttpServletResponse();
      filter.doFilter(request,response,(req,res)->{});
      assertEquals(i<2?200:429,response.getStatus());
      if(i==2) assertEquals("60",response.getHeader("Retry-After"));
    }
  }
}
