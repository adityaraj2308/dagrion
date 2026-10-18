package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.catalina.valves.ValveBase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class ProxyTrustTest {
  record Observation(String address, boolean secure) {}
  Observation forwarded(String peer,String claimed,String trusted) throws Exception {
    var request=new Request(new Connector());
    var coyote=new org.apache.coyote.Request();
    coyote.remoteAddr().setString(peer); coyote.scheme().setString("http");
    coyote.getMimeHeaders().addValue("X-Forwarded-For").setString(claimed);
    coyote.getMimeHeaders().addValue("X-Forwarded-Proto").setString("https");
    request.setCoyoteRequest(coyote); request.setRemoteAddr(peer); request.setRemoteHost(peer);
    var response=new Response(); response.setCoyoteResponse(new org.apache.coyote.Response());
    var observed=new AtomicReference<Observation>();
    var valve=new RemoteIpValve(); valve.setInternalProxies(trusted);
    valve.setRemoteIpHeader("X-Forwarded-For"); valve.setProtocolHeader("X-Forwarded-Proto");
    valve.setNext(new ValveBase() {
      public void invoke(Request req,Response res) {observed.set(new Observation(req.getRemoteAddr(),req.isSecure()));}
    });
    valve.invoke(request,response);
    return observed.get();
  }
  @Test void onlyExactProxyCanForwardAddressAndHttps() throws Exception {
    String trust="172\\.30\\.98\\.2";
    assertEquals(new Observation("203.0.113.10",true),forwarded("172.30.98.2","203.0.113.10",trust));
    assertEquals(new Observation("172.30.98.3",false),forwarded("172.30.98.3","203.0.113.10",trust));
    assertEquals(new Observation("198.51.100.20",false),forwarded("198.51.100.20","203.0.113.10",trust));
    assertEquals(new Observation("172.30.98.2",false),forwarded("172.30.98.2","203.0.113.10","(?!)"));
  }
  @Test void clientBucketsAreSeparateAndForgedHeadersCannotRotateDirectBucket() throws Exception {
    var filter=new Security.AuthFilter(mock(JwtDecoder.class),mock(JdbcTemplate.class),"unused", "",2,2);
    for(String client:new String[]{"203.0.113.10","203.0.113.11"}) {
      String resolved=forwarded("172.30.98.2",client,"172\\.30\\.98\\.2").address();
      for(int i=0;i<2;i++) assertEquals(200,request(filter,resolved,"arbitrary-"+i));
      assertEquals(429,request(filter,resolved,"new-header"));
    }
    assertEquals(200,request(filter,"198.51.100.20","203.0.113.1"));
    assertEquals(200,request(filter,"198.51.100.20","203.0.113.2"));
    assertEquals(429,request(filter,"198.51.100.20","203.0.113.3"));
  }
  int request(Security.AuthFilter filter,String peer,String spoof) throws Exception {
    var request=new MockHttpServletRequest("POST","/api/auth/login"); request.setRemoteAddr(peer);
    request.addHeader("X-Forwarded-For",spoof);
    var response=new MockHttpServletResponse();
    filter.doFilter(request,response,(req,res)->{});
    return response.getStatus();
  }
}
