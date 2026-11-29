package com.foodnotfound.util;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

/** #18 the JDK-only SMTP client against a tiny fake SMTP server on localhost (plain mode, no TLS, no real email). */
class SmtpMailerTest {

 /** A one-connection fake server: answers each command with a scripted reply and records what the client sent. */
 static final class FakeSmtp implements AutoCloseable {
  final ServerSocket server;
  final String[] commands = new String[50]; int count = 0;
  volatile String data = null;
  final Thread thread;
  final String authReply;

  FakeSmtp(String authReply) throws Exception {
   this.authReply = authReply;
   server = new ServerSocket(0);
   thread = new Thread(this::run);
   thread.setDaemon(true);
   thread.start();
  }
  int port() { return server.getLocalPort(); }

  private void run() {
   try(Socket s = server.accept()) {
    s.setSoTimeout(5000);
    InputStream in = s.getInputStream(); OutputStream out = s.getOutputStream();
    send(out, "220 fake.smtp ESMTP ready");
    int authStep = 0;
    while(true) {
     String line = readLine(in);
     if(line==null) return;
     synchronized(this) { commands[count++] = line; }
     if(authStep==1) { authStep=2; send(out, "334 UGFzc3dvcmQ6"); continue; }
     if(authStep==2) { authStep=0; send(out, authReply); continue; }
     if(line.startsWith("EHLO")) { send(out, "250-fake.smtp greets you"); send(out, "250-8BITMIME"); send(out, "250-AUTH LOGIN PLAIN"); send(out, "250 SIZE 10240000"); }
     else if(line.equals("AUTH LOGIN")) { authStep=1; send(out, "334 VXNlcm5hbWU6"); }
     else if(line.startsWith("MAIL FROM:")) send(out, "250 2.1.0 OK");
     else if(line.startsWith("RCPT TO:")) send(out, "250 2.1.5 OK");
     else if(line.equals("DATA")) {
      send(out, "354 end with <CRLF>.<CRLF>");
      ByteArrayOutputStream d = new ByteArrayOutputStream();
      while(true) { // read until CRLF.CRLF
       int b = in.read(); if(b<0) return;
       d.write(b);
       String sofar = d.toString(StandardCharsets.UTF_8);
       if(sofar.endsWith("\r\n.\r\n")) { data = sofar; break; }
      }
      send(out, "250 2.0.0 queued");
     }
     else if(line.equals("QUIT")) { send(out, "221 bye"); return; }
     else send(out, "502 unknown");
    }
   } catch(Exception ignored) {}
  }
  private static void send(OutputStream out, String line) throws Exception { out.write((line+"\r\n").getBytes(StandardCharsets.UTF_8)); out.flush(); }
  private static String readLine(InputStream in) throws Exception {
   ByteArrayOutputStream b = new ByteArrayOutputStream(); int c;
   while((c = in.read())!=-1) { if(c=='\n') break; if(c!='\r') b.write(c); }
   return c==-1 && b.size()==0 ? null : b.toString(StandardCharsets.UTF_8);
  }
  synchronized String[] sent() { String[] r = new String[count]; for(int i=0;i<count;i++) r[i]=commands[i]; return r; }
  @Override public void close() throws Exception { server.close(); }
 }

 @Test void fullConversationWithAuthLoginDotStuffingAndEncodedSubject() throws Exception {
  try(FakeSmtp fake = new FakeSmtp("235 2.7.0 Authentication successful")) {
   SmtpMailer m = new SmtpMailer("localhost", fake.port(), SmtpMailer.Security.PLAIN, "sender@gmail.com", "app pass 123", "sender@gmail.com");
   assertTrue(m.isConfigured());
   m.send("26005281@siswa.um.edu.my", "404 Food Not Found — your verification code",
    "Hi,\n.hidden line starts with a dot\n..two dots\nCode:\n    123456\n.\nend 吃饭");
   fake.thread.join(3000);
   String[] c = fake.sent();
   assertEquals("EHLO gmail.com", c[0]);
   assertEquals("AUTH LOGIN", c[1]);
   assertEquals(Base64.getEncoder().encodeToString("sender@gmail.com".getBytes(StandardCharsets.UTF_8)), c[2]);
   assertEquals(Base64.getEncoder().encodeToString("app pass 123".getBytes(StandardCharsets.UTF_8)), c[3]);
   assertEquals("MAIL FROM:<sender@gmail.com> BODY=8BITMIME", c[4]);
   assertEquals("RCPT TO:<26005281@siswa.um.edu.my>", c[5]);
   assertEquals("DATA", c[6]);
   assertEquals("QUIT", c[7]);
   assertEquals(8, c.length);

   String d = fake.data;
   assertNotNull(d);
   String expectedSubject = "=?UTF-8?B?"+Base64.getEncoder().encodeToString("404 Food Not Found — your verification code".getBytes(StandardCharsets.UTF_8))+"?=";
   assertTrue(d.contains("\r\nSubject: "+expectedSubject+"\r\n"), d);
   assertTrue(d.startsWith("From: 404 Food Not Found <sender@gmail.com>\r\n"));
   assertTrue(d.contains("\r\nTo: <26005281@siswa.um.edu.my>\r\n"));
   assertTrue(d.contains("\r\nContent-Type: text/plain; charset=UTF-8\r\n"));
   assertTrue(d.contains("\r\nMIME-Version: 1.0\r\n"));
   assertTrue(d.contains("\r\nDate: "));
   assertTrue(d.contains("\r\n\r\nHi,\r\n"));                    // blank line between headers and body
   assertTrue(d.contains("\r\n..hidden line starts with a dot\r\n")); // dot-stuffed
   assertTrue(d.contains("\r\n...two dots\r\n"));
   assertTrue(d.contains("\r\n..\r\nend 吃饭\r\n"));                 // a lone "." line can't end the mail early
   assertTrue(d.endsWith("end 吃饭\r\n.\r\n"));
   assertFalse(d.replace("\r\n", "").contains("\n"), "every line ends in CRLF");
  }
 }

 @Test void rejectedPasswordFailsWithoutLeakingIt() throws Exception {
  try(FakeSmtp fake = new FakeSmtp("535 5.7.8 Username and Password not accepted")) {
   SmtpMailer m = new SmtpMailer("localhost", fake.port(), SmtpMailer.Security.PLAIN, "sender@gmail.com", "secret-pw", "sender@gmail.com");
   java.io.IOException e = assertThrows(java.io.IOException.class, () -> m.send("26005281@siswa.um.edu.my", "s", "b"));
   assertTrue(e.getMessage().contains("535"));
   assertFalse(e.getMessage().contains("secret-pw"));
   assertFalse(e.getMessage().contains(Base64.getEncoder().encodeToString("secret-pw".getBytes(StandardCharsets.UTF_8))));
  }
 }

 @Test void notConfiguredAndBadAddresses() throws Exception {
  assertFalse(new SmtpMailer("", 465, "ssl", "", "", "").isConfigured());
  assertFalse(new SmtpMailer("smtp.gmail.com", 465, "ssl", "your.address@gmail.com", "replace_me", "your.address@gmail.com").isConfigured());
  assertTrue(new SmtpMailer("smtp.gmail.com", 465, "ssl", "me@gmail.com", "abcd efgh ijkl mnop", "").isConfigured()); // from defaults to username
  SmtpMailer m = new SmtpMailer("localhost", 1, SmtpMailer.Security.PLAIN, "", "", "me@gmail.com");
  assertThrows(java.io.IOException.class, () -> m.send("x@y.com\r\nBcc: evil@z.com", "s", "b")); // header injection refused
  assertEquals("plain ascii", SmtpMailer.encodeHeader("plain ascii"));
  assertEquals("=?UTF-8?B?"+Base64.getEncoder().encodeToString("吃".getBytes(StandardCharsets.UTF_8))+"?=", SmtpMailer.encodeHeader("吃"));
 }
}
