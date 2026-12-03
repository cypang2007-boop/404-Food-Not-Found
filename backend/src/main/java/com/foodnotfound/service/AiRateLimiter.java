package com.foodnotfound.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.function.LongSupplier;

/**
 * Caps how often one caller can use the AI-backed endpoints, so nobody can script calls and burn the
 * team's AI quota. A caller is a signed-in student ID, or "ip:&lt;address&gt;" for guests (so changing a guest
 * id doesn't reset the count). Fixed one-minute windows, plain arrays (assignment rule).
 */
@Service
public class AiRateLimiter {
 static final int MAX_CALLERS = 4096;
 private static final long WINDOW_MILLIS = 60_000;

 private final int perMinute;
 private final LongSupplier clock;
 private final String[] callers = new String[MAX_CALLERS];
 private final long[] windowStart = new long[MAX_CALLERS];
 private final int[] used = new int[MAX_CALLERS];
 private int count;

 @Autowired
 public AiRateLimiter(@Value("${ai.rate.per-minute:30}") int perMinute) {
  this(perMinute, System::currentTimeMillis);
 }

 AiRateLimiter(int perMinute, LongSupplier clock) {
  this.perMinute = perMinute;
  this.clock = clock;
 }

 /** Counts one AI call for this caller; throws 429 AI_RATE_LIMITED once the minute's allowance is used. */
 public synchronized void check(String caller) {
  if(perMinute <= 0) return;
  long now = clock.getAsLong();
  int i = slotFor(caller == null ? "unknown" : caller, now);
  if(i < 0 || used[i] >= perMinute)
   throw new RateLimitedException("AI_RATE_LIMITED", "The assistant is getting a lot of requests from you — wait a minute and try again");
  used[i]++;
 }

 private int slotFor(String caller, long now) {
  int free = -1;
  for(int i=0;i<count;i++) {
   boolean expired = now - windowStart[i] >= WINDOW_MILLIS;
   if(caller.equals(callers[i])) {
    if(expired) { windowStart[i] = now; used[i] = 0; }
    return i;
   }
   if(expired && free < 0) free = i;
  }
  if(free < 0 && count < MAX_CALLERS) free = count++;
  if(free < 0) return -1;
  callers[free] = caller;
  windowStart[free] = now;
  used[free] = 0;
  return free;
 }
}
