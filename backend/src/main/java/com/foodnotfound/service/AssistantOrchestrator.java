package com.foodnotfound.service;

import com.foodnotfound.service.assistant.*;
import com.foodnotfound.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Unified assistant — thin coordinator (spec v3, SPEC_UNIFIED_ASSISTANT.md). #100 the old 1035-line class is
 * split into focused parts in service.assistant:
 *   SessionStore (private sessions, #7) → SlotExtractor + WhenParser (rules, #8 #52–#60) → IntentRouter (#62)
 *   → a specialist (Carpool / Plan / Food / Smalltalk) builds a Java Draft from verified data
 *   → ReplyComposer makes at most ONE AI call and runs the grounding gate (#9 #65–#67).
 * Java decides everything; the AI only re-words. Nothing is created from chat: joins and taste notes
 * are buttons the student confirms ("forget spicy" is the one exception, and it lists what it removed).
 */
@Service
public class AssistantOrchestrator {
 private final SessionStore sessions;
 private final ReplyComposer composer;
 private final CarpoolManager carpools;
 private final CarpoolSpecialist carpool;
 private final PlanSpecialist plan;
 private final FoodSpecialist food;
 private final SmalltalkSpecialist smalltalk;
 private final TasteMemory memory;
 // AI plan B: the sources of StudentContext (any may be null in plain tests: then the student has no context)
 private final AuthManager auth;
 private final ProfileStore profiles;
 private final PreferenceManager preferences;
 private final RideHistory history;
 // AI plan D: web search for intercity trips and breakdown news (no search when the server has no key)
 private WebSpecialist web = new WebSpecialist(null);
 @Autowired(required=false) public void setWebSearch(WebSearchService w) { this.web = new WebSpecialist(w); }
 // rides plan #7: ride alerts come first on the Rides card
 private RideWatches watches;
 @Autowired(required=false) public void setWatches(RideWatches w) { this.watches = w; }

 /** Tests: default estimates, 200 sessions. */
 public AssistantOrchestrator(AIHelper ai, CarpoolManager carpools, RestaurantManager restaurants, ReviewManager reviews,
                              PreferenceManager preferences, Recommender recommender) {
  this(ai, carpools, restaurants, reviews, preferences, recommender, null, null, null,
   "RM2-4 per person per trip", "RM1.5-2.5 per km", "30-60 minutes typical", 200);
 }

 /** Tests of AI plan B: a student context from these sources. */
 public AssistantOrchestrator(AIHelper ai, CarpoolManager carpools, RestaurantManager restaurants, ReviewManager reviews,
                              PreferenceManager preferences, Recommender recommender, ProfileStore profiles,
                              AuthManager auth, RideHistory history) {
  this(ai, carpools, restaurants, reviews, preferences, recommender, profiles, auth, history,
   "RM2-4 per person per trip", "RM1.5-2.5 per km", "30-60 minutes typical", 200);
 }

 @Autowired
 public AssistantOrchestrator(AIHelper ai, CarpoolManager carpools, RestaurantManager restaurants, ReviewManager reviews,
                              PreferenceManager preferences, Recommender recommender, ProfileStore profiles,
                              AuthManager auth, RideHistory history,
                              @Value("${assistant.estimates.transit-fare:RM2-4 per person per trip}") String transitFare,
                              @Value("${assistant.estimates.grab-per-km:RM1.5-2.5 per km}") String grabPerKm,
                              @Value("${assistant.estimates.transit-minutes:30-60 minutes typical}") String transitMinutes,
                              @Value("${assistant.sessions.max:200}") int maxSessions) {
  this.auth = auth;
  this.profiles = profiles;
  this.preferences = preferences;
  this.history = history;
  this.sessions = new SessionStore(maxSessions);
  this.composer = new ReplyComposer(ai);
  this.carpools = carpools;
  this.carpool = new CarpoolSpecialist(carpools, profiles);
  this.plan = new PlanSpecialist(carpools, carpool, transitFare, grabPerKm, transitMinutes);
  this.memory = new TasteMemory(preferences);
  this.food = new FoodSpecialist(restaurants, reviews, preferences, recommender, memory);
  this.smalltalk = new SmalltalkSpecialist(restaurants, carpools);
 }

 /**
  * One chat turn. studentId = the signed-in student (from the token) or null for a guest.
  * An unknown or foreign sessionId silently starts a new private session (#7).
  */
 public TurnResult chat(String studentId, String sessionId, String text) {
  if(text==null || text.isBlank()) throw new IllegalArgumentException("Text is required");
  if(text.length()>1000) throw new IllegalArgumentException("Message is too long (max 1000 characters)");
  ConversationSession s = sessions.obtain(sessionId, studentId);
  synchronized(s) { return turn(s, text.trim(), studentId); }
 }

 /**
  * B5: the gentle card's line and the area it is about (both null = show nothing). kind "alert" = a ride a
  * "Tell me when someone goes" alert was waiting for (groupId and day say which), "habit" = the usual.
  */
 public record Nudge(String text, String area, String kind, String groupId, String day) {}

 /** B5 + rides plan #7: a ride alert's answer first, else a personal line, from the ride board only. */
 public Nudge nudge(String studentId) {
  if(watches!=null) {
   RideWatches.Hit[] hits = watches.hits(studentId, carpools);
   if(hits.length>0) {
    com.foodnotfound.model.CarpoolGroup g = hits[0].group();
    String name = carpools.restaurantName(g);
    String when = TimeUtil.departureLabel(TimeUtil.parseOrNull(g.getDepartureDateTime()));
    String text = "Your ride alert: someone started a ride to "+(name!=null ? name+" ("+g.getDestinationArea()+")" : g.getDestinationArea())
     +", "+when+". "+(g.getSeatsLeft()==1 ? "1 seat" : g.getSeatsLeft()+" seats")+" left.";
    return new Nudge(text, g.getDestinationArea(), "alert", g.getGroupId(), hits[0].watch().day());
   }
  }
  StudentContext me = StudentContext.build(studentId, auth, profiles, preferences, history);
  String text = PersonalSpecialist.nudge(me, carpools, TimeUtil.now());
  return new Nudge(text, text==null ? null : me.usualArea, text==null ? null : "habit", null, null);
 }

 /** A brand-new session id for the "New conversation" button. */
 public String reset(String studentId) { return sessions.create(studentId).getSessionId(); }

 /** Forget the in-memory session state for an account that is being deleted. */
 public void deleteForStudent(String studentId) { sessions.deleteForStudent(studentId); }

 private TurnResult turn(ConversationSession s, String original, String studentId) {
  Turns.log(s, "user", original);
  // AI plan B: who this is (null for a guest), and "the usual" / "same as last time" turned into a normal request
  StudentContext me = StudentContext.build(studentId, auth, profiles, preferences, history);
  PersonalSpecialist.Expansion ex = PersonalSpecialist.expand(original, me, TimeUtil.now(), carpools);
  String text = ex!=null && ex.text()!=null ? ex.text() : original;
  String pending = Turns.takePending(s);
  SlotExtractor.Extraction x = SlotExtractor.extract(text, TimeUtil.now(), s.getSlots(), pending);
  String intent = Turns.hasPrefOffer(s) && Turns.isYesNo(text) ? IntentRouter.PREFS
   : IntentRouter.route(text, x, Turns.intent(s), pending!=null);
  TurnContext ctx = Turns.context(s, text, x, carpools.getMinLeadMinutes());
  ctx.setMe(me);
  if(ex!=null && ex.text()==null) { // a shortcut the app can't fill yet: say so honestly, change nothing
   Draft d = PersonalSpecialist.leadOnly(ex.lead());
   return Turns.finish(ctx, d, IntentRouter.GENERAL, new String[]{ex.lead(), "java"});
  }
  if(Turns.isTopic(intent)) Turns.apply(ctx);
  Draft d = IntentRouter.CLOCK.equals(intent) ? smalltalk.clock(ctx, pending)
   : IntentRouter.WEB.equals(intent) ? web.answer(ctx, WebSpecialist.plan(text))
   : IntentRouter.CHITCHAT.equals(intent) ? smalltalk.chitChat(ctx, IntentRouter.chitChatKind(" "+text.toLowerCase(java.util.Locale.ROOT)+" ", text, x, pending!=null))
   : dispatch(intent, ctx);
  if(IntentRouter.CLOCK.equals(intent)) Turns.keepPending(s, pending); // the trip question is still open
  if(ex!=null) d = PersonalSpecialist.withLead(d, ex.lead());
  d = Turns.offerMemory(memory, ctx, intent, d); // module 5: "I'm vegetarian" → a "Remember this" button (never saved here)
  String[] composed = composer.compose(ctx, d);
  return Turns.finish(ctx, d, intent, composed);
 }

 private Draft dispatch(String intent, TurnContext ctx) {
  switch(intent) {
   case IntentRouter.CARPOOL: return carpool.search(ctx);
   case IntentRouter.RETURN_TRIP: return carpool.returnTrip(ctx);
   case IntentRouter.JOIN: return carpool.join(ctx);
   case IntentRouter.PLAN: return plan.plan(ctx);
   case IntentRouter.COMPARE: return plan.compare(ctx);
   case IntentRouter.MAPS: return plan.maps(ctx);
   case IntentRouter.FOOD: return food.handle(ctx);
   case IntentRouter.PREFS: return memory.prefs(ctx);
   case IntentRouter.GREETING: return smalltalk.greeting(ctx);
   case IntentRouter.OUT_OF_DOMAIN: return smalltalk.outOfDomain(ctx);
   case IntentRouter.REFUSAL: return smalltalk.refusal(ctx);
   case IntentRouter.DEESCALATE: return smalltalk.deescalate(ctx);
   default: return smalltalk.general(ctx);
  }
 }
}
