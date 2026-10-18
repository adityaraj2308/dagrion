package io.dagrion;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounds JSON bodies even with chunked encoding and direct backend access. */
@Component @Order(-200)
public class RequestLimits extends OncePerRequestFilter {
  private final int max;
  public RequestLimits(@Value("${MAX_REQUEST_BYTES:131072}") int max) {
    if(max<1024 || max>1048576) throw new IllegalArgumentException("MAX_REQUEST_BYTES must be 1024..1048576");
    this.max=max;
  }
  protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws IOException,ServletException {
    if(!req.getRequestURI().startsWith("/api/") || !java.util.Set.of("POST","PUT","PATCH","DELETE").contains(req.getMethod())) {chain.doFilter(req,res);return;}
    byte[] body=req.getInputStream().readNBytes(max+1);
    if(body.length>max) {res.sendError(413);return;}
    chain.doFilter(new HttpServletRequestWrapper(req) {
      public ServletInputStream getInputStream() {
        var input=new ByteArrayInputStream(body);
        return new ServletInputStream() {
          public int read(){return input.read();}
          public boolean isFinished(){return input.available()==0;}
          public boolean isReady(){return true;}
          public void setReadListener(ReadListener listener){throw new UnsupportedOperationException();}
        };
      }
      public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),java.nio.charset.StandardCharsets.UTF_8));}
    },res);
  }
}
