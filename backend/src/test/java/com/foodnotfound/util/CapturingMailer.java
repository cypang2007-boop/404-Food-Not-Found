package com.foodnotfound.util;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * #18 test Mailer: keeps every "sent" email in arrays instead of sending it, so tests can read the code.
 * Use @Import(CapturingMailer.Config.class) in a @SpringBootTest to replace SmtpMailer (no network ever).
 */
public class CapturingMailer implements Mailer {
 private final String[] to = new String[200], subject = new String[200], body = new String[200];
 private int count = 0;
 public boolean fail = false;   // true → send() throws, like an SMTP outage

 @Override public boolean isConfigured() { return true; }

 @Override public synchronized void send(String to, String subject, String body) throws IOException {
  if(fail) throw new IOException("fake SMTP outage (535 secret details)");
  this.to[count] = to; this.subject[count] = subject; this.body[count] = body; count++;
 }

 public synchronized int count() { return count; }
 public synchronized String lastTo() { return count==0 ? null : to[count-1]; }
 public synchronized String lastSubject() { return count==0 ? null : subject[count-1]; }
 public synchronized String lastBody() { return count==0 ? null : body[count-1]; }

 /** The 6-digit code in the newest email to this address. */
 public synchronized String lastCodeFor(String address) {
  for(int i=count-1;i>=0;i--) if(to[i].equals(address)) {
   Matcher m = Pattern.compile("(?m)^\\s+(\\d{6})\\s*$").matcher(body[i]);
   if(m.find()) return m.group(1);
  }
  throw new AssertionError("no code emailed to "+address);
 }

 @TestConfiguration
 public static class Config {
  @Bean @Primary public CapturingMailer capturingMailer() { return new CapturingMailer(); }
 }
}
