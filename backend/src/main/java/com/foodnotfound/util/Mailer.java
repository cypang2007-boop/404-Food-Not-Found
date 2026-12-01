package com.foodnotfound.util;
import java.io.IOException;

/**
 * #18 sends one plain-text email. The real one is SmtpMailer; tests plug in a capturing one so they can
 * read the verification code without any network.
 */
public interface Mailer {
 /** false = no SMTP server set up → AuthManager writes the code to the server log instead (demo mode). */
 boolean isConfigured();
 /** Sends the email or throws (the caller turns any failure into 503 EMAIL_FAILED without details). */
 void send(String to, String subject, String body) throws IOException;
}
