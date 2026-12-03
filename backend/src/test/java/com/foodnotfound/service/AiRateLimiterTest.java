package com.foodnotfound.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiRateLimiterTest {
 @Test void allowsUpToTheLimitPerCallerThenRefusesUntilTheWindowEnds() {
  long[] now = {0};
  AiRateLimiter limiter = new AiRateLimiter(3, () -> now[0]);
  for(int i=0;i<3;i++) limiter.check("26000001");
  RateLimitedException e = assertThrows(RateLimitedException.class, () -> limiter.check("26000001"));
  assertEquals("AI_RATE_LIMITED", e.getCode());

  limiter.check("26000002");          // other callers are unaffected
  limiter.check("ip:10.0.0.9");

  now[0] += 60_000;                   // next window
  limiter.check("26000001");
 }

 @Test void zeroOrNegativeLimitTurnsLimitingOff() {
  AiRateLimiter limiter = new AiRateLimiter(0, () -> 0);
  for(int i=0;i<1000;i++) limiter.check("26000001");
 }

 @Test void staysBoundedWhenManyCallersAppear() {
  long[] now = {0};
  AiRateLimiter limiter = new AiRateLimiter(2, () -> now[0]);
  for(int i=0;i<AiRateLimiter.MAX_CALLERS;i++) limiter.check("ip:" + i);
  // table full of live windows: a new caller is refused rather than evicting someone's live window
  assertThrows(RateLimitedException.class, () -> limiter.check("ip:new"));
  now[0] += 60_000;                   // old windows expire and their slots are reused
  limiter.check("ip:new");
 }
}
