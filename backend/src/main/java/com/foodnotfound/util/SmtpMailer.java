package com.foodnotfound.util;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

/**
 * #18 sends the verification email with plain SMTP over a socket — only the JDK, no mail library.
 *
 * The conversation (RFC 5321), each line ending in CRLF, the server answering with a 3-digit code:
 *   S: 220 hello            (greeting)
 *   C: EHLO localhost       S: 250-... / 250 ...      (multi-line: "250-" means more lines follow)
 *   [STARTTLS mode: C: STARTTLS  S: 220  → switch the socket to TLS → EHLO again]
 *   C: AUTH LOGIN           S: 334   C: base64(username)  S: 334   C: base64(password)  S: 235
 *   C: MAIL FROM:<from>     S: 250
 *   C: RCPT TO:<to>         S: 250
 *   C: DATA                 S: 354
 *   C: headers, blank line, body, then a line with only "."      S: 250
 *   C: QUIT                 S: 221
 * A body line that starts with "." gets an extra "." (dot-stuffing) so it can't end the message early.
 *
 * Modes: ssl = implicit TLS (port 465, e.g. smtp.gmail.com), starttls = plain then upgrade (port 587,
 * e.g. smtp.office365.com). "plain" (no TLS at all) exists only for the unit test's fake local server.
 * Settings come from application.properties / config.properties (mail.smtp.*, mail.from). The password is
 * never logged or put in an exception message.
 */
@Component
public class SmtpMailer implements Mailer {
 enum Security { SSL, STARTTLS, PLAIN }

 private static final int TIMEOUT_MILLIS = 15_000;
 private static final SecureRandom RANDOM = new SecureRandom();

 private final String host, username, password, from;
 private final int port;
 private final Security security;

 @Autowired
 public SmtpMailer(@Value("${mail.smtp.host:}") String host, @Value("${mail.smtp.port:465}") int port,
                   @Value("${mail.smtp.security:ssl}") String security, @Value("${mail.smtp.username:}") String username,
                   @Value("${mail.smtp.password:}") String password, @Value("${mail.from:}") String from) {
  this(host, port, "starttls".equalsIgnoreCase(security==null ? "" : security.trim()) ? Security.STARTTLS : Security.SSL,
   username, password, from);
 }

 /** Package-private: tests use Security.PLAIN against a fake server on localhost. */
 SmtpMailer(String host, int port, Security security, String username, String password, String from) {
  this.host = host==null ? "" : host.trim();
  this.port = port;
  this.security = security;
  this.username = username==null ? "" : username.trim();
  this.password = password==null ? "" : password.trim();
  String f = from==null ? "" : from.trim();
  this.from = f.isEmpty() ? this.username : f; // Gmail/Outlook: the sender is usually the login address
 }

 @Override public boolean isConfigured() {
  // a copied-but-unedited config.example.properties (password "replace_me") counts as not configured
  return !host.isEmpty() && !from.isEmpty() && !"replace_me".equals(password) && !from.startsWith("your.address@");
 }

 @Override public void send(String to, String subject, String body) throws IOException {
  if(!isConfigured()) throw new IOException("SMTP is not configured");
  if(!safeAddress(to) || !safeAddress(from)) throw new IOException("Bad email address"); // no header injection
  Socket socket = null;
  try {
   if(security==Security.SSL) {
    socket = SSLSocketFactory.getDefault().createSocket();
    verifyHostname((SSLSocket) socket);
   } else socket = new Socket();
   socket.connect(new InetSocketAddress(host, port), TIMEOUT_MILLIS);
   socket.setSoTimeout(TIMEOUT_MILLIS);
   Conversation c = new Conversation(socket);
   c.expect(220);                                   // greeting
   String caps = c.command("EHLO "+helloName(), 250);
   if(security==Security.STARTTLS) {
    if(!hasCapability(caps, "STARTTLS")) throw new IOException("Server does not offer STARTTLS");
    c.command("STARTTLS", 220);
    SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(socket, host, port, true);
    verifyHostname(tls);
    tls.setSoTimeout(TIMEOUT_MILLIS);
    tls.startHandshake();
    socket = tls;
    c = new Conversation(tls);
    caps = c.command("EHLO "+helloName(), 250);      // capabilities can change after TLS
   }
   if(!username.isEmpty()) {
    c.command("AUTH LOGIN", 334);
    c.secretCommand(base64(username), 334);
    c.secretCommand(base64(password), 235);          // never echoed into errors
   }
   c.command("MAIL FROM:<"+from+">"+(hasCapability(caps, "8BITMIME") ? " BODY=8BITMIME" : ""), 250);
   c.command("RCPT TO:<"+to+">", 250, 251);
   c.command("DATA", 354);
   c.writeRaw(message(from, to, subject, body));
   c.command(".", 250);                            // end of message
   try { c.command("QUIT", 221); } catch(IOException ignored) { /* the mail is already accepted */ }
  } finally {
   if(socket!=null) try { socket.close(); } catch(IOException ignored) {}
  }
 }

 // ---------- message building ----------
 /** Headers + blank line + body, CRLF line endings, dot-stuffed. Ends with CRLF (the "." line is sent after). */
 static String message(String from, String to, String subject, String body) {
  StringBuilder m = new StringBuilder();
  m.append("From: 404 Food Not Found <").append(from).append(">\r\n");
  m.append("To: <").append(to).append(">\r\n");
  m.append("Subject: ").append(encodeHeader(subject)).append("\r\n");
  m.append("Date: ").append(ZonedDateTime.now(TimeUtil.ZONE).format(DateTimeFormatter.RFC_1123_DATE_TIME)).append("\r\n");
  m.append("Message-ID: <").append(randomId()).append('@').append(domainOf(from)).append(">\r\n");
  m.append("MIME-Version: 1.0\r\n");
  m.append("Content-Type: text/plain; charset=UTF-8\r\n");
  m.append("Content-Transfer-Encoding: 8bit\r\n");
  m.append("\r\n");
  String[] lines = (body==null ? "" : body).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
  for(String line:lines) {
   if(line.startsWith(".")) m.append('.');        // dot-stuffing (RFC 5321 §4.5.2)
   m.append(line).append("\r\n");
  }
  return m.toString();
 }

 /** RFC 2047: non-ASCII header text as =?UTF-8?B?base64?= (the subject has an em dash). Plain ASCII stays as is. */
 static String encodeHeader(String text) {
  String t = text==null ? "" : text.replace("\r", " ").replace("\n", " ");
  boolean ascii = true;
  for(int i=0;i<t.length();i++) if(t.charAt(i)>126 || t.charAt(i)<32) { ascii = false; break; }
  return ascii ? t : "=?UTF-8?B?"+base64(t)+"?=";
 }

 static String base64(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }

 private static boolean safeAddress(String a) {
  return a!=null && a.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
 }

 private static boolean hasCapability(String ehloReply, String cap) {
  for(String line:ehloReply.split("\n")) {
   String l = line.trim().toUpperCase();
   if(l.length()>=4) l = l.substring(4); // drop "250-" / "250 "
   if(l.equals(cap) || l.startsWith(cap+" ")) return true;
  }
  return false;
 }

 /** Without this a TLS socket accepts ANY valid certificate, even one for another host. */
 private static void verifyHostname(SSLSocket s) {
  SSLParameters p = s.getSSLParameters();
  p.setEndpointIdentificationAlgorithm("HTTPS");
  s.setSSLParameters(p);
 }

 private String helloName() { String d = domainOf(from); return d.isEmpty() ? "localhost" : d; }
 private static String domainOf(String address) { if(address==null) return "localhost"; int at = address.indexOf('@'); return at<0 ? "localhost" : address.substring(at+1); }
 private static String randomId() { return Long.toHexString(RANDOM.nextLong() & Long.MAX_VALUE)+"."+System.currentTimeMillis(); }

 // ---------- one SMTP conversation over a socket ----------
 private static final class Conversation {
  private final InputStream in;
  private final OutputStream out;
  Conversation(Socket s) throws IOException { in = s.getInputStream(); out = s.getOutputStream(); }

  /** Sends one command line and checks the reply code; returns the full (multi-line) reply. */
  String command(String line, int... okCodes) throws IOException {
   out.write((line+"\r\n").getBytes(StandardCharsets.UTF_8));
   out.flush();
   return expect(line.split(" ")[0], okCodes);
  }
  /** Same, but the line is a secret (password): an error says "AUTH" and never repeats what was sent. */
  void secretCommand(String line, int okCode) throws IOException {
   out.write((line+"\r\n").getBytes(StandardCharsets.UTF_8));
   out.flush();
   expect("AUTH", okCode);
  }
  void writeRaw(String text) throws IOException { out.write(text.getBytes(StandardCharsets.UTF_8)); out.flush(); }

  String expect(int... okCodes) throws IOException { return expect("greeting", okCodes); }

  /** Reads lines until one has a space after the code ("250 OK"); "250-..." lines mean more follow. */
  private String expect(String what, int... okCodes) throws IOException {
   StringBuilder all = new StringBuilder();
   String line;
   do {
    line = readLine();
    if(line.length()<3) throw new IOException("SMTP server sent a bad reply to "+what);
    all.append(line).append('\n');
   } while(line.length()>3 && line.charAt(3)=='-');
   int code;
   try { code = Integer.parseInt(line.substring(0, 3)); } catch(NumberFormatException e) { throw new IOException("SMTP server sent a bad reply to "+what); }
   for(int ok:okCodes) if(code==ok) return all.toString();
   throw new IOException("SMTP "+what+" failed with "+code);
  }

  private String readLine() throws IOException {
   ByteArrayOutputStream b = new ByteArrayOutputStream();
   int c;
   while((c = in.read())!=-1) {
    if(c=='\n') break;
    if(c!='\r') b.write(c);
    if(b.size()>4096) throw new IOException("SMTP reply line too long");
   }
   if(c==-1 && b.size()==0) throw new IOException("SMTP server closed the connection");
   return b.toString(StandardCharsets.UTF_8);
  }
 }
}
