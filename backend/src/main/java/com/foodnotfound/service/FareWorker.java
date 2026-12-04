package com.foodnotfound.service;

import com.foodnotfound.api.MyRapidFares;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Keeps the Rapid KL fares in FareBook up to date, in the background:
 *  1. a plan needs a fare that is not saved → asked from MyRapid at once (the plan waits at most PLAN_BUDGET_MS);
 *     what does not arrive in time is queued and fetched a few seconds later, ready for the next plan;
 *  2. every saved fare older than REFRESH_DAYS is checked again, the oldest first.
 * Between background requests it waits GAP_MS, so MyRapid sees at most one request every few seconds.
 * A fare MyRapid could not give is not asked again for a day. "fares.worker=false" (tests) never starts the thread.
 *
 * Plain arrays and counters (course rule): the queue is a ring of fixed size.
 */
@Service
public class FareWorker {
 static final int GAP_MS = 3000, IDLE_MS = 60_000, PLAN_BUDGET_MS = 2000, REQUEST_TIMEOUT_MS = 4000;
 static final int REFRESH_DAYS = 7, MAX_QUEUE = 200, MAX_MISSES = 500;
 private static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");

 /** One fare to fetch. For a train run: from/to are the first and last stations; routeId is unused. */
 record Job(String kind, String line, String routeId, String fromId, String toId, String fromName, String toName,
            double fLat, double fLon, double tLat, double tLon) {
  String key() { return kind + "|" + (FareBook.RAIL.equals(kind) ? "" : routeId) + "|" + fromId + "|" + toId; }
 }

 private final FareBook book;
 private final MyRapidFares myrapid;
 private final boolean enabled;
 private final Job[] queue = new Job[MAX_QUEUE];
 private int head, size;
 private final String[] missKeys = new String[MAX_MISSES];
 private final LocalDateTime[] missUntil = new LocalDateTime[MAX_MISSES];
 private int missNext;
 private volatile Thread thread;
 private volatile boolean stopping;

 @org.springframework.beans.factory.annotation.Autowired
 public FareWorker(FareBook book, MyRapidFares myrapid, @Value("${fares.worker:true}") boolean enabled) {
  this.book = book; this.myrapid = myrapid; this.enabled = enabled;
 }

 @PostConstruct
 public void start() {
  if(!enabled || !myrapid.isOnline() || thread != null) {
   System.out.println("Fares: background updates off (saved fares only)");
   return;
  }
  Thread t = new Thread(this::run, "fare-worker");
  t.setDaemon(true);
  thread = t;
  t.start();
  System.out.println("Fares: background updates on (one MyRapid request every " + GAP_MS / 1000 + " s at most, weekly re-check)");
 }

 @PreDestroy
 public void stop() { stopping = true; Thread t = thread; if(t != null) t.interrupt(); }

 private void run() {
  while(!stopping) {
   try {
    Job j = take();
    if(j == null) {
     FareBook.Entry old = book.oldestBefore(now().minusDays(REFRESH_DAYS), e -> missedRecently(e.key()));
     if(old != null) j = new Job(old.kind(), old.line(), old.routeId(), old.fromStopId(), old.toStopId(), old.fromName(), old.toName(),
      old.fromLat(), old.fromLon(), old.toLat(), old.toLon());
    }
    if(j == null) { Thread.sleep(IDLE_MS); continue; }
    fetch(j, REQUEST_TIMEOUT_MS); // a failure is remembered for a day: the old fare stays, others go first
    Thread.sleep(GAP_MS);
   } catch(InterruptedException e) {
    if(stopping) return;
   } catch(RuntimeException e) {
    System.err.println("Fare worker: " + e.getClass().getSimpleName() + " (continuing)");
   }
  }
 }

 /**
  * The fares of one way there.
  * Precondition: legs from JourneyPlanner (rides carry routeId and stop ids); when = the planned departure;
  * deadline = System.currentTimeMillis() by which this plan must stop waiting for MyRapid.
  * Postcondition: never null; total only when every ride has a fare; fares still missing are queued.
  */
 public FareBook.Fares price(JourneyPlanner.Leg[] legs, LocalDateTime when, long deadline) {
  int n = legs.length, unknown = 0;
  FareBook.Fare[] per = new FareBook.Fare[n];
  boolean[] same = new boolean[n];
  for(int i = 0; i < n; i++) {
   JourneyPlanner.Leg l = legs[i];
   if(l.mode().equals("WALK")) continue;
   Job job;
   if(l.mode().equals("RAIL")) {
    int last = i; // back-to-back trains (walks between are changes inside the network) are one integrated fare
    for(int k = i + 1; k < n; k++) {
     if(legs[k].mode().equals("RAIL")) last = k;
     else if(!legs[k].mode().equals("WALK")) break;
    }
    for(int k = i + 1; k <= last; k++) if(legs[k].mode().equals("RAIL")) same[k] = true;
    JourneyPlanner.Leg end = legs[last];
    job = new Job(FareBook.RAIL, l.line(), null, l.fromStopId(), end.toStopId(), l.fromName(), end.toName(), l.fromLat(), l.fromLon(), end.toLat(), end.toLon());
    per[i] = lookup(job, when, deadline);
    if(per[i] == null) unknown++;
    i = last;
    continue;
   }
   job = new Job(FareBook.BUS, l.line(), l.routeId(), l.fromStopId(), l.toStopId(), l.fromName(), l.toName(), l.fromLat(), l.fromLon(), l.toLat(), l.toLon());
   per[i] = lookup(job, when, deadline);
   if(per[i] == null) unknown++;
  }
  return new FareBook.Fares(per, same, unknown == 0 ? total(per) : null, unknown);
 }

 /** Saved fare, else asked now (within the deadline), else queued for the background. */
 private FareBook.Fare lookup(Job j, LocalDateTime when, long deadline) {
  if(j.fromId() == null || j.toId() == null || (FareBook.BUS.equals(j.kind()) && j.routeId() == null)) return null;
  FareBook.Fare f = saved(j);
  if(f != null || missedRecently(j.key())) return f;
  long left = deadline - System.currentTimeMillis();
  if(myrapid.isOnline() && left > 500 && fetch(j, (int) Math.min(REQUEST_TIMEOUT_MS, left), when)) return saved(j);
  enqueue(j);
  return null;
 }

 private FareBook.Fare saved(Job j) {
  return FareBook.RAIL.equals(j.kind()) ? book.rail(j.fromId(), j.toId()) : book.bus(j.routeId(), j.fromId(), j.toId());
 }

 private boolean has(Job j) { return saved(j) != null; } // saved and recent enough to show

 private boolean fetch(Job j, int timeoutMs) { return fetch(j, timeoutMs, null); }

 /** Asks MyRapid and saves the answer. Postcondition: true when a fare was saved. */
 boolean fetch(Job j, int timeoutMs, LocalDateTime when) {
  int[] a = FareBook.RAIL.equals(j.kind())
   ? myrapid.rail(j.fromId(), j.toId(), timeoutMs)
   : myrapid.bus(j.routeId(), j.line(), j.fromId(), j.toId(), j.fLat(), j.fLon(), j.tLat(), j.tLon(), busTime(when), timeoutMs);
  if(a == null) { rememberMiss(j.key()); return false; }
  book.put(new FareBook.Entry(j.kind(), nz(j.line()), FareBook.RAIL.equals(j.kind()) ? "" : j.routeId(), j.fromId(), j.toId(),
   nz(j.fromName()), nz(j.toName()), j.fLat(), j.fLon(), j.tLat(), j.tLon(), a[0], a[1], a[2], now().withNano(0),
   FareBook.RAIL.equals(j.kind()) ? MyRapidFares.SOURCE_RAIL : MyRapidFares.SOURCE_BUS));
  return true;
 }

 /** MyRapid's planner only answers for times the bus runs: the planned time if it is soon, else the next weekday 10 am. */
 static LocalDateTime busTime(LocalDateTime when) {
  LocalDateTime now = now();
  if(when != null && !when.isBefore(now.minusMinutes(5)) && when.isBefore(now.plusDays(14))) return when;
  LocalDate d = now.toLocalDate().plusDays(1);
  while(d.getDayOfWeek().getValue() >= 6) d = d.plusDays(1);
  return LocalDateTime.of(d, LocalTime.of(10, 0));
 }

 static FareBook.Fare total(FareBook.Fare[] per) {
  int cash = 0, cashless = 0, concession = 0;
  String oldest = null;
  boolean any = false;
  for(FareBook.Fare f : per) {
   if(f == null) continue;
   any = true;
   cash = add(cash, f.cashSen()); cashless = add(cashless, f.cashlessSen()); concession = add(concession, f.concessionSen());
   if(oldest == null || f.checkedOn().compareTo(oldest) < 0) oldest = f.checkedOn();
  }
  return any ? new FareBook.Fare(cash, cashless, concession, oldest, "MyRapid") : null;
 }

 /** Unknown (-1) in any part makes that payment type unknown in the total. */
 private static int add(int sum, int sen) { return sum < 0 || sen < 0 ? -1 : sum + sen; }

 private synchronized void enqueue(Job j) {
  for(int i = 0; i < size; i++) if(queue[(head + i) % MAX_QUEUE].key().equals(j.key())) return;
  if(size == MAX_QUEUE) return; // full: it will be asked for again by a later plan
  queue[(head + size) % MAX_QUEUE] = j;
  size++;
 }

 private synchronized Job take() {
  while(size > 0) {
   Job j = queue[head];
   queue[head] = null;
   head = (head + 1) % MAX_QUEUE; size--;
   if(!has(j)) return j;
  }
  return null;
 }

 synchronized int queued() { return size; }

 private synchronized void rememberMiss(String key) {
  missKeys[missNext] = key; missUntil[missNext] = now().plusDays(1);
  missNext = (missNext + 1) % MAX_MISSES;
 }

 private synchronized boolean missedRecently(String key) {
  LocalDateTime now = now();
  for(int i = 0; i < MAX_MISSES; i++) if(key.equals(missKeys[i]) && missUntil[i].isAfter(now)) return true;
  return false;
 }

 private static LocalDateTime now() { return LocalDateTime.now(KL); }
 private static String nz(String s) { return s == null ? "" : s; }
}
