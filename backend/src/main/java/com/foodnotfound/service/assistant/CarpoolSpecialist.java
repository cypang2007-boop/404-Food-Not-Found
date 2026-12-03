package com.foodnotfound.service.assistant;

import com.foodnotfound.model.CarpoolGroup;
import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.GroupSummary;
import com.foodnotfound.model.MatchResult;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.service.CarpoolManager;
import com.foodnotfound.service.ProfileStore;
import com.foodnotfound.util.TimeUtil;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Carpool ride-buddy help. Java (CarpoolManager) finds and ranks the groups; this class only turns the
 * verified results into a reply plus buttons. It never joins anyone (#61 join = a confirm button).
 * #53 only findExplainedMatches results are "matches"; findWiderMatches results are listed separately as
 *     other times the same day, outside the window, and are never the best fit.
 */
public class CarpoolSpecialist {
 static final String JOIN_RULE = "\n\nJoining is your choice: tap a Join button and confirm. Nothing is booked — you arrange the ride together in the group chat.";
 static final String SIGN_IN = "\n\nSign in with your student ID and PIN (top of the page) to join a group.";
 private static final int SAME_DAY_WINDOW = 12*60;
 // final browser test: the AI kept adding its own (half-English) "tap Join… nothing is booked" line above Java's
 static final String END_AFTER_LIST = "Stop after the list: no closing sentence about joining, confirming or booking — the app appends that line itself.";
 private final CarpoolManager carpools;
 private final ProfileStore profiles; // spec v3 #2: residence (KK8 etc.) informs pickup suggestions

 public CarpoolSpecialist(CarpoolManager carpools, ProfileStore profiles) { this.carpools = carpools; this.profiles = profiles; }

 /** Spec v3 #2: the student's residence (e.g. KK8) is a natural default pickup. */
 private String residenceOf(TurnContext ctx) {
  if(profiles==null || !ctx.signedIn()) return null;
  try {
   String r = profiles.get(ctx.userId(), "residence");
   if(r==null || r.isBlank() || r.equalsIgnoreCase("Live outside campus")) return null;
   return r;
  } catch(RuntimeException e) { return null; }
 }

 // QA round 3: the fixed safety lines follow the student's language (the AI may only reword the list above them)
 static String joinRule(TurnContext ctx) {
  String lang = ReplyComposer.language(ctx.text);
  if(lang.startsWith("Bahasa")) return "\n\nJoin atau tidak, awak yang pilih: tekan butang Join dan sahkan. Tiada apa-apa ditempah — korang atur sendiri dalam group chat.";
  if(lang.startsWith("Simplified")) return "\n\n加不加入由你决定：点 Join 按钮并确认。我们不会帮你订车——你们在群聊里一起安排。";
  return JOIN_RULE;
 }
 static String signIn(TurnContext ctx) {
  String lang = ReplyComposer.language(ctx.text);
  if(lang.startsWith("Bahasa")) return "\n\nLog masuk dengan ID pelajar dan PIN (di atas halaman) untuk join group.";
  if(lang.startsWith("Simplified")) return "\n\n请先用学号和 PIN 登录（页面顶部），才能加入群组。";
  return SIGN_IN;
 }
 private static String askTime(TurnContext ctx) {
  String lang = ReplyComposer.language(ctx.text);
  if(lang.startsWith("Bahasa")) return "\n\nAtau beritahu masa awak (cth. 7pm) dan saya cari yang paling dekat.";
  if(lang.startsWith("Simplified")) return "\n\n或者告诉我你的出发时间（例如 7pm），我帮你找最接近的。";
  return "\n\nOr tell me your time (e.g. 7pm) and I'll find who leaves closest to it.";
 }

 // ================= find groups =================
 public Draft search(TurnContext ctx) { return search(ctx, ctx.slots().get("destination"), false); }

 /** #26 the ride back is its own trip: groups heading to the return place. */
 public Draft returnTrip(TurnContext ctx) {
  String to = ctx.slots().get("returnTo");
  if(to==null) { ctx.session.pendingSlot = "destination"; return Draft.text("Where do you want to get back to? (e.g. KK8 or Universiti Malaya)"); }
  return search(ctx, to, true);
 }

 private Draft search(TurnContext ctx, String dest, boolean returning) {
  Slots s = ctx.slots();
  if(ctx.tooFar!=null) return tooFar(ctx);
  String low = " "+ctx.text.toLowerCase(Locale.ROOT)+" ";
  if(!returning && wantsOwnRide(low)) return create(ctx, dest);            // v3 "Start my own ride" chip
  // v3 "Who's going out tonight?" / "Any rides tomorrow?" chips: the day's board, unless THIS message names a place
  // (QA round 1: an SS2 from an earlier turn made "Any rides tomorrow?" ask "what time?" instead of listing)
  if(WHO_GOING.matcher(low).find() && ctx.x.destination==null) return whoIsGoing(ctx);
  if(!returning && dest!=null && IntentRouter.isNearbyFollowUp(low, ctx.text)) { // v3 "Nearby areas?" chip
   LocalDateTime when = ctx.departure();
   if(when!=null) return nearby(ctx, dest, when);
  }
  if(dest==null) {
   ctx.session.pendingSlot = "destination";
   return Draft.text("I can look for ride-buddy groups. Where are you heading? (an area such as SS2, Bangsar or Mid Valley)");
  }
  LocalDateTime dep = ctx.departure();
  if(dep==null && s.get("date")!=null && !returning) {
   // QA round 1: "我想今晚去ss2" — a place and a day but no clock time: show that day's rides there first
   Draft board = dayBoard(ctx, dest, LocalDate.parse(s.get("date")));
   if(board.listed!=null && board.listed.length>0) {
    ctx.session.pendingSlot = "time";
    board.suffix = (ctx.signedIn() ? joinRule(ctx) : signIn(ctx))+askTime(ctx);
    return board;
   }
  }
  if(dep==null) {
   ctx.session.pendingSlot = "time";
   String day = s.get("date")==null ? "" : " on "+WhenParser.dayLabel(LocalDate.parse(s.get("date")));
   return Draft.text("Got it — "+dest+day+". What time do you want to leave? (e.g. 7pm)");
  }
  String iso = TimeUtil.minutes(dep);
  try { carpools.validateDeparture(iso); }
  catch(IllegalArgumentException e) { ctx.session.pendingSlot = "time"; return Draft.text(timeProblem(ctx, dep, e.getMessage())); }
  MatchResult[] matches, wider;
  try {
   String pickup = s.get("pickup")!=null ? s.get("pickup") : residenceOf(ctx); // KK8 student → KK8 pickup by default
   matches = carpools.findExplainedMatches(dest, iso, s.getInt("flexBefore"), s.getInt("flexAfter"), pickup, ctx.userId());
   if(s.get("pickup")==null && pickup!=null) ctx.note("Suggested pickup "+pickup+" from your residence — say a different pickup point if you want.");
   wider = otherTimesSameDay(carpools.findWiderMatches(dest, iso, SAME_DAY_WINDOW, ctx.userId()), matches, dep.toLocalDate());
  } catch(IllegalArgumentException e) {
   s.clear("destination"); ctx.session.pendingSlot = "destination";
   return Draft.text(e.getMessage()+". Where are you heading?");
  }
  Integer size = s.getInt("groupSize");
  StringBuilder facts = new StringBuilder(), text = new StringBuilder();
  String looking = (returning ? "Ride back to " : "Looking for: ")+dest+" · "+WhenParser.label(dep)+extras(s);
  facts.append("REQUEST: ").append(looking).append('\n');
  text.append(looking).append("\n\n");
  String[] listed = new String[matches.length+wider.length];
  boolean numbered = listed.length>1; // polish: rides are described like a person would ("the first one"), never by internal ID
  int n = 0;
  Draft d = new Draft();
  if(matches.length>0) {
   facts.append("MATCHES (inside the student's time window ").append(window(s)).append("):\n");
   text.append(matches.length==1 ? "1 group fits your time:\n" : matches.length+" groups fit your time:\n");
   for(MatchResult m:matches) { String line = line(numbered ? n+1 : 0, m, size, true); facts.append(line).append('\n'); text.append(line).append('\n'); listed[n++] = m.getGroupId(); }
   String best = "Best fit: "+(numbered ? "the first one" : "this one")+" — "+bestReason(matches[0]);
   facts.append(best).append('\n');
   text.append(best).append('\n');
   d.mustMention = matches[0].getDestinationArea(); // the AI must keep the top ride's place (it never sees group IDs)
  } else {
   facts.append("MATCHES: none inside the time window\n");
   text.append("No open group to ").append(dest).append(" leaves around ").append(WhenParser.clock(dep.getHour(), dep.getMinute())).append(".\n");
  }
  if(wider.length>0) {
   String head = "Other times the same day (outside your "+window(s)+" window — not matches for your time):";
   facts.append("OTHER TIMES ").append(head).append('\n');
   text.append('\n').append(head).append('\n');
   for(MatchResult m:wider) { String line = line(numbered ? n+1 : 0, m, size, false); facts.append(line).append('\n'); text.append(line).append('\n'); listed[n++] = m.getGroupId(); }
   d.noPick = matches.length==0;
  }
  if(n==0) {
   // spec v3 point 7b: with no rides at all, proactively offer public transport with a prepared route
   text.append("You could create your own group — tap “Create my own group” to prefill the form (nothing is created until you press Create).\n");
   text.append("Or go by train or bus: I've prepared the transit route from campus — real times and fares on the map.\n");
   String mapsUrl = "https://www.google.com/maps/dir/?api=1&origin="
    + java.net.URLEncoder.encode("Universiti Malaya", java.nio.charset.StandardCharsets.UTF_8)
    + "&destination=" + java.net.URLEncoder.encode(dest, java.nio.charset.StandardCharsets.UTF_8)
    + "&travelmode=transit";
   d.action(new TurnResult.Action("open_maps", "Transit route to "+dest, mapsUrl));
  }
  d.fallback = text.toString().trim();
  d.compose(facts.toString(), n==0
   ? "Say that no open group goes there around that time; they can create their own group with the button, or take public transport with the prepared transit route link."
   : "Tell the student what was found in a friendly way. Keep every ride's place, day, time and seats; refer to rides by place and time (or \"the first one\"), never by an ID. If MATCHES is not empty, say the first one is the best fit and why. "
    + "Mention OTHER TIMES groups only as other times outside their window. "+END_AFTER_LIST);
  d.maxWords = 120;
  d.javaWhenEnglish = true; // the numbered Java list is exact; the AI only re-words it for BM/中文 (#59)
  d.listed = copy(listed, n);
  d.suffix = ctx.signedIn() ? (n>0 ? joinRule(ctx) : "") : (n>0 ? signIn(ctx) : "");
  if(ctx.signedIn()) for(int i=0;i<Math.min(n, 4);i++) d.action(joinAction(i<matches.length ? matches[i] : wider[i-matches.length]));
  d.action(new TurnResult.Action("fill_carpool", n==0 ? "Create my own group" : "Create my own group instead", fillValue(dest, iso, s)));
  return d;
 }

 // ================= v3 board-style answers (the suggestion chips must lead somewhere useful) =================
 private static final Pattern WHO_GOING = Pattern.compile(
  "(?i)\\b(?:who'?s going|whos going|who is going|anyone going|anybody going|who'?s out|any rides|rides (?:today|tonight|tomorrow)|siapa pergi|siapa nak pergi|siapa nak keluar|siapa keluar|ada sesiapa|sesiapa nak pergi|ada orang nak pergi)\\b|谁去|有人去|有谁|谁要去|谁出去");
 private static final int MAX_BOARD_LINES = 5;

 static boolean wantsOwnRide(String low) {
  return IntentRouter.has(low, "start my own ride|start my own group|my own ride|own ride|start a ride|create my own group|create my own|create a group|start a group|own group|perjalanan sendiri|mulakan perjalanan")
   || low.contains("自己发起");
 }

 /** "Who's going out tonight?" — the day's board (Java's list), not a question back. */
 Draft whoIsGoing(TurnContext ctx) { return dayBoard(ctx, null, ctx.x.when.date!=null ? ctx.x.when.date : ctx.now.toLocalDate()); }

 /** The day's board (to one area and its neighbours when dest is set); "tonight" in the morning = from 5 pm. */
 private Draft dayBoard(TurnContext ctx, String dest, LocalDate day) {
  GroupSummary[] all = carpools.boardDay(day, dest, ctx.userId());
  boolean today = day.equals(ctx.now.toLocalDate());
  boolean askedTonight = IntentRouter.has(" "+ctx.text.toLowerCase(Locale.ROOT)+" ", "tonight|tonite|malam ni|malam ini") || ctx.text.contains("今晚");
  if(today && askedTonight && ctx.now.getHour()<17) { // QA round 1: a 1 pm ride is not "tonight"
   GroupSummary[] evening = fromHour(all, 17);
   if(evening.length>0) all = evening; else askedTonight = false;
  }
  String when = today ? (ctx.now.getHour()>=17 || askedTonight ? "tonight" : "today")
   : day.equals(ctx.now.toLocalDate().plusDays(1)) ? "tomorrow" : "on "+WhenParser.dayLabel(day);
  Draft d = new Draft();
  String lang = langCode(ctx.text);
  String whenL = pick(lang, when,
   when.equals("tonight") ? "malam ni" : when.equals("today") ? "hari ini" : when.equals("tomorrow") ? "esok" : "pada "+WhenParser.dayLabel(day),
   when.equals("tonight") ? "今晚" : when.equals("today") ? "今天" : when.equals("tomorrow") ? "明天" : WhenParser.dayLabel(day));
  if(all.length==0) {
   d.fallback = pick(lang, "No one has posted a ride "+when+" yet. Start your own and others can join — or tell me where and when you're going.",
    "Belum ada sesiapa post perjalanan "+whenL+". Mulakan sendiri dan orang lain boleh join — atau beritahu saya ke mana dan pukul berapa.",
    whenL+"还没有人发起行程。你可以自己发起，让别人加入——或者告诉我你要去哪里、几点。");
   d.listed = new String[0];
   d.suggestions = today ? new String[]{"Start my own ride", "Any rides tomorrow?"} : new String[]{"Start my own ride", "Who's going out tonight?"};
   d.action(new TurnResult.Action("fill_carpool", "Create my own group", fillValue(null, null, ctx.slots())));
   return d;
  }
  StringBuilder b = new StringBuilder(pick(lang,
   "Rides "+(dest==null ? "" : "to "+dest+" ")+when+" ("+all.length+(all.length==1 ? " group" : " groups")+"):\n",
   "Perjalanan "+(dest==null ? "" : "ke "+dest+" ")+whenL+" ("+all.length+" kumpulan):\n",
   whenL+(dest==null ? "" : "去 "+dest+" ")+"的行程（"+all.length+" 个）：\n"));
  int n = Math.min(all.length, MAX_BOARD_LINES);
  String[] listed = new String[n];
  boolean firstJoinable = false;
  for(int i=0;i<n;i++) {
   GroupSummary g = all[i];
   b.append(n>1 ? (i+1)+". " : "").append(cardLine(g, lang)).append('\n');
   listed[i] = g.groupId();
   boolean joinable = "OPEN".equals(g.status()) && g.seatsLeft()>0 && !Boolean.TRUE.equals(g.mine());
   if(i==0) firstJoinable = joinable;
   if(joinable && ctx.signedIn()) d.action(joinAction(g));
  }
  if(all.length>n) b.append(pick(lang, "…and "+(all.length-n)+" more on the Rides board.\n",
   "…dan "+(all.length-n)+" lagi di papan Rides.\n", "…还有 "+(all.length-n)+" 个在 Rides 页面。\n"));
  d.fallback = b.toString().trim();
  // QA round 1: a BM / 中文 question gets the list in that language (English skips the AI call)
  d.compose("RIDES (Java's board list — exact):\n"+d.fallback, "List these rides for the student. Keep every place, day, time, "
   + "seat count, pickup and fare estimate exactly as given (fares are estimates). Do not add rides and never show an ID. "+END_AFTER_LIST);
  d.javaWhenEnglish = true;
  d.mustMention = all[0].destinationArea();
  d.listed = listed;
  d.suffix = ctx.signedIn() ? joinRule(ctx) : signIn(ctx);
  d.suggestions = firstJoinable && ctx.signedIn() ? new String[]{"Join the first one", "Start my own ride", today ? "Any rides tomorrow?" : "Who's going out tonight?"}
   : new String[]{"Start my own ride", today ? "Any rides tomorrow?" : "Who's going out tonight?"};
  return d;
 }

 /** "Nearby areas?" — groups the same day to areas next to the destination (AreaDirectory neighbours), any time. */
 Draft nearby(TurnContext ctx, String dest, LocalDateTime dep) {
  GroupSummary[] day = carpools.boardDay(dep.toLocalDate(), dest, ctx.userId());
  GroupSummary[] tmp = new GroupSummary[day.length]; int n = 0;
  for(GroupSummary g:day) if(Boolean.TRUE.equals(g.nearby()) && "OPEN".equals(g.status()) && g.seatsLeft()>0 && !Boolean.TRUE.equals(g.mine()) && n<MAX_BOARD_LINES) tmp[n++] = g;
  String[] next = AreaDirectory.neighboursOf(dest);
  String names = next.length==0 ? "" : " ("+String.join(", ", next)+")";
  Draft d = new Draft();
  String lang = langCode(ctx.text);
  String dayL = WhenParser.dayLabel(dep.toLocalDate());
  if(n==0) {
   // spec v3 point 7b: proactively offer public transport with a route link, not just "start your own"
   String mapsUrl = "https://www.google.com/maps/dir/?api=1&origin="
    + java.net.URLEncoder.encode("Universiti Malaya", java.nio.charset.StandardCharsets.UTF_8)
    + "&destination=" + java.net.URLEncoder.encode(dest, java.nio.charset.StandardCharsets.UTF_8)
    + "&travelmode=transit";
   d.fallback = pick(lang, "No open groups to "+dest+names+" on "+dayL+" yet. Two ways forward: start your own ride (others going your way can join), or take public transport — I've prepared the route from campus, with real times and fares on the map.",
    "Tiada kumpulan ke "+dest+names+" pada "+dayL+" lagi. Dua pilihan: mulakan perjalanan sendiri (orang lain boleh join), atau naik pengangkutan awam — saya dah sediakan laluan dari kampus; masa dan tambang sebenar ada di peta.",
    dayL+"去 "+dest+names+" 的行程还没有。两个选择：自己发起行程（同路的人可以加入），或者搭公共交通——我已经准备好从校园出发的路线；实际时间和车费在地图上。");
   d.listed = new String[0];
   d.suggestions = new String[]{"Start my own ride", "Who's going out tonight?"};
   d.action(new TurnResult.Action("fill_carpool", "Create my own group", fillValue(dest, TimeUtil.minutes(dep), ctx.slots())));
   d.action(new TurnResult.Action("open_maps", "Transit route to "+dest, mapsUrl));
   return d;
  }
  StringBuilder b = new StringBuilder(pick(lang,
   "Groups to areas next to "+dest+" on "+dayL+" — nearby, not the same destination:\n",
   "Kumpulan ke kawasan berdekatan "+dest+" pada "+dayL+" — dekat, tapi bukan destinasi yang sama:\n",
   dayL+"去 "+dest+" 附近地区的行程——在附近，但不是同一个目的地：\n"));
  String[] listed = new String[n];
  for(int i=0;i<n;i++) {
   b.append(n>1 ? (i+1)+". " : "").append(cardLine(tmp[i], lang)).append('\n');
   listed[i] = tmp[i].groupId();
   if(ctx.signedIn()) d.action(joinAction(tmp[i]));
  }
  d.fallback = b.toString().trim();
  d.listed = listed;
  d.suffix = ctx.signedIn() ? joinRule(ctx) : signIn(ctx);
  d.suggestions = ctx.signedIn() ? new String[]{"Join the first one", "Start my own ride"} : new String[]{"Start my own ride", "Who's going out tonight?"};
  return d;
 }

 /** "Start my own ride": the create form prefilled from the conversation — never created from chat. */
 Draft create(TurnContext ctx, String dest) {
  Slots s = ctx.slots();
  if(dest==null) {
   ctx.session.pendingSlot = "destination";
   return Draft.text("Sure — where is your ride going? (an area such as SS2, Bangsar or Mid Valley)");
  }
  LocalDateTime dep = ctx.departure();
  if(dep==null) {
   ctx.session.pendingSlot = "time";
   return Draft.text("Okay — your own ride to "+dest+". What time do you want to leave? (e.g. 7pm)");
  }
  String iso = TimeUtil.minutes(dep);
  try { carpools.validateDeparture(iso); }
  catch(IllegalArgumentException e) { ctx.session.pendingSlot = "time"; return Draft.text(timeProblem(ctx, dep, e.getMessage())); }
  Integer size = s.getInt("groupSize");
  FareEstimate fare = FareEstimate.of(dest, size==null ? 4 : size, 1, carpools.getFareRates());
  Draft d = Draft.text("Your own ride: "+dest+" · "+WhenParser.label(dep)+(size==null ? "" : " · "+size+" people in total")
   +(fare==null ? "" : " · "+fare.label())
   +".\nTap “Create my own group” to open the form prefilled — nothing is created until you press Create there.");
  if(!ctx.signedIn()) d.suffix = "\n\nSign in with your student ID and PIN (top of the page) to create a group.";
  d.action(new TurnResult.Action("fill_carpool", "Create my own group", fillValue(dest, iso, s)));
  d.suggestions = new String[]{"Who's going out tonight?", "Plan my trip"};
  return d;
 }

 /**
 * Final browser check: when the AI is slow (20 s timeout) this Java list IS the reply, so it must be in the
  * student's language too — a BM question got an English list under a BM footer. lang = en | ms | zh.
  */
 static String cardLine(GroupSummary g, String lang) {
  StringBuilder b = new StringBuilder(g.destinationArea()+" · "+dayWords(g.departureLabel(), lang)+" · "+seats(g.seatsLeft(), lang));
  if(g.pickupPoint()!=null) b.append(" · ").append(pick(lang, "pickup "+g.pickupPoint(), "ambil di "+g.pickupPoint(), g.pickupPoint()+" 上车"));
  if(g.fareEstimate()!=null) b.append(" · ").append(fareLabel(g.fareEstimate(), lang));
  if(Boolean.TRUE.equals(g.mine())) b.append(" · ").append(pick(lang, "you're in it", "awak dah dalam ride ni", "你已在这个行程里"));
  return b.toString();
 }

 /** en | ms | zh from the student's current message. */
 static String langCode(String text) {
  String l = ReplyComposer.language(text);
  return l.startsWith("Simplified Chinese") ? "zh" : l.startsWith("Bahasa") ? "ms" : "en";
 }

 static String pick(String lang, String en, String ms, String zh) { return "zh".equals(lang) ? zh : "ms".equals(lang) ? ms : en; }

 /** "Tomorrow 7:00 pm" → "Esok 7:00 pm" / "明天 7:00 pm" (weekday labels like "Wed 2 Dec, 7:00 pm" stay as they are). */
 static String dayWords(String label, String lang) {
  if(label==null || "en".equals(lang)) return label;
  String[][] words = {{"Tonight","Malam ni","今晚"},{"Today","Hari ini","今天"},{"Tomorrow","Esok","明天"}};
  for(String[] w:words) if(label.startsWith(w[0])) return ("ms".equals(lang) ? w[1] : w[2])+label.substring(w[0].length());
  return label;
 }

 static String seats(int left, String lang) {
  if("en".equals(lang)) return seats(left);
  if(left<=0) return pick(lang, "full", "penuh", "已满");
  return pick(lang, "", "tinggal "+left+" tempat", "剩 "+left+" 位");
 }

 /** Same numbers as the English label, reworded: "≈ RM 3–4 seorang kalau 4 orang kongsi (anggaran)". */
 static String fareLabel(com.foodnotfound.model.FareEstimate f, String lang) {
  if("en".equals(lang)) return f.label();
  java.util.regex.Matcher m = java.util.regex.Pattern.compile("(RM [0-9.]+(?:–[0-9.]+)?)").matcher(f.label());
  String rm = m.find() ? m.group(1) : "RM ?";
  return pick(lang, f.label(), "≈ "+rm+" seorang kalau "+f.sharedBy()+" orang kongsi (anggaran)", f.sharedBy()+" 人分摊每人约 "+rm+"（估价）");
 }

 static TurnResult.Action joinAction(GroupSummary g) {
  LocalDateTime dep = CarpoolManager.parseDeparture(g.departureDateTime());
  return new TurnResult.Action("join_group", joinLabel(g.destinationArea(), dep), g.groupId(),
   confirmText(g.destinationArea(), dep));
 }

 // ================= #61 "join it" / "the second one" / "GR-3" (a typed ID still works; replies never show one) =================
 private static final Pattern GROUP_ID = Pattern.compile("(?i)\\bgr-?\\s?(\\d+)\\b");
 private static final Pattern ORDINAL = Pattern.compile("(?i)\\b(?:#|no\\.?|number|option|group)\\s?(\\d)\\b|\\b(first|1st|second|2nd|third|3rd|fourth|4th|last|pertama|kedua|ketiga|terakhir)\\b|第([一二三四1-4])");

 public Draft join(TurnContext ctx) {
  if(!ctx.signedIn()) return Draft.text("Sign in first (student ID + PIN at the top of the page) — then I can show you the Join button for that group.");
  String[] listed = ctx.session.lastListed;
  String id = null, note = null;
  Matcher g = GROUP_ID.matcher(ctx.text);
  if(g.find()) id = "GR-"+g.group(1);
  else {
   int index = ordinal(ctx.text, listed.length);
   if(listed.length==0) return Draft.text("I haven't listed any groups in this chat yet. Tell me where and when (e.g. \"SS2 tomorrow 7pm\") and I'll show you the ones you can join.");
   if(index<0) { index = 0; if(listed.length>1) note = "you said \"it\", so I took the first group I listed"; }
   if(index>=listed.length) return Draft.text("I only listed "+listed.length+(listed.length==1?" ride":" rides")+" — say “join the first one”"+(listed.length>1 ? " or “join the second one”" : "")+".");
   id = listed[index];
  }
  CarpoolGroup grp = carpools.getGroup(id);
  if(grp==null) return Draft.text("I can't find that ride — it may have closed. Ask me for rides again and I'll list the current ones.");
  LocalDateTime dep = CarpoolManager.parseDeparture(grp.getDepartureDateTime());
  String ride = "the ride to "+grp.getDestinationArea()+" ("+TimeUtil.departureLabel(dep)+")";
  if(grp.isMember(ctx.userId())) return Draft.text("You're already in "+ride+" — open it under Your trips in Rides to chat with them.");
  if(!"OPEN".equals(grp.getStatus())) return Draft.text(capital(ride)+" can't be joined any more (it is "+grp.getStatus().toLowerCase(Locale.ROOT)+"). Want me to look for other rides?");
  ctx.note(note);
  String label = joinLabel(grp.getDestinationArea(), dep);
  Draft d = Draft.text(grp.getDestinationArea()+" · "+TimeUtil.departureLabel(dep)+" · "+seats(grp.getSeatsLeft())
   +". Tap “"+label+"” and confirm — I never join a group for you.");
  d.action(new TurnResult.Action("join_group", label, grp.getGroupId(), confirmText(grp.getDestinationArea(), dep)));
  return d;
 }

 // ================= helpers =================
 Draft tooFar(TurnContext ctx) { // #60
  ctx.session.pendingSlot = "time";
  LocalDate last = ctx.now.toLocalDate().plusDays(WhenParser.MAX_DAYS_AHEAD);
  return Draft.text("I can only plan up to "+WhenParser.MAX_DAYS_AHEAD+" days ahead (until "+WhenParser.dayLabel(last)+"), and "+ctx.tooFar
   +" is further than that — carpool groups can't be created that early. Ask me again nearer the time, or pick a day within the next two weeks.");
 }

 static String timeProblem(TurnContext ctx, LocalDateTime dep, String why) {
  if(dep.isAfter(ctx.now)) return WhenParser.label(dep)+" is too soon: "+why.toLowerCase(Locale.ROOT)+". What time works instead?";
  ctx.slots().clear("date");
  return WhenParser.label(dep)+" has already passed (it's "+WhenParser.label(ctx.now)+" in Malaysia now). Which day did you mean — tomorrow?";
 }

 static TurnResult.Action joinAction(MatchResult m) {
  LocalDateTime dep = CarpoolManager.parseDeparture(m.getDepartureDateTime());
  return new TurnResult.Action("join_group", joinLabel(m.getDestinationArea(), dep), m.getGroupId(),
   confirmText(m.getDestinationArea(), dep));
 }

 /** The confirm question — the ride in words; the group ID only travels in the action value. */
 static String confirmText(String dest, LocalDateTime dep) {
  return "Join the ride to "+dest+", "+TimeUtil.departureLabel(dep)+"? You'll be in its group chat and the others will see your student ID.";
 }

 /** "1 seat left" / "3 seats left" / "full". */
 static String seats(int left) { return left<=0 ? "full" : left==1 ? "1 seat left" : left+" seats left"; }

 /** "Join SS2 · 7:30 pm" (with the day when it isn't today: "Join SS2 · Tomorrow 7:00 pm"). */
 static String joinLabel(String dest, LocalDateTime dep) {
  String when = TimeUtil.departureLabel(dep);
  if(dep.toLocalDate().equals(TimeUtil.now().toLocalDate())) when = WhenParser.clock(dep.getHour(), dep.getMinute());
  return "Join "+dest+" · "+when;
 }

 /** "destination|yyyy-MM-ddTHH:mm|groupSize|pickup|returnBy" (contract §5). */
 static String fillValue(String dest, String iso, Slots s) {
  return nz(dest)+"|"+nz(iso)+"|"+nz(s.get("groupSize"))+"|"+nz(s.get("pickup"))+"|"+nz(s.get("returnBy"));
 }

 private static String line(int no, MatchResult m, Integer size, boolean match) {
  LocalDateTime dep = CarpoolManager.parseDeparture(m.getDepartureDateTime());
  // no = 0 → a single ride, not numbered
  StringBuilder b = new StringBuilder((no>0 ? no+". " : "")+m.getDestinationArea()+" · "+TimeUtil.departureLabel(dep)
   +" · "+seats(m.getSeatsLeft())+" · "+m.getTimeExplanation());
  if(match && "NEARBY_AREA".equals(m.getMatchType())) b.append(" · ").append(m.getWhyMatched());
  if(m.getPickupPoint()!=null) b.append(" · pickup ").append(m.getPickupPoint()).append(Boolean.TRUE.equals(m.getPickupMatch()) ? " (same as yours)" : "");
  if(m.getReturnNote()!=null) b.append(" · ").append(m.getReturnNote());
  if(size!=null) b.append(m.getSeatsLeft()>=size ? " · room for all "+size+" of you" : " · not enough seats for all "+size+" of you");
  if(m.getFareEstimate()!=null) b.append(" · ").append(m.getFareEstimate().label());
  return b.toString();
 }

 private static String bestReason(MatchResult m) {
  String r = m.getMinutesFromQuery()==0 ? "leaves at your exact time" : "closest to your time ("+m.getTimeExplanation()+")";
  if("NEARBY_AREA".equals(m.getMatchType())) r += ", but it goes to a nearby area, not the same one";
  if(Boolean.TRUE.equals(m.getPickupMatch())) r += ", same pickup point";
  return r;
 }

 private static String extras(Slots s) {
  StringBuilder b = new StringBuilder();
  if(s.get("pickup")!=null) b.append(" · pickup ").append(s.get("pickup"));
  if(s.get("groupSize")!=null) b.append(" · ").append(s.get("groupSize")).append(" of you");
  if(s.get("flexBefore")!=null) b.append(" · can leave up to ").append(s.get("flexBefore")).append(" min earlier");
  if(s.get("flexAfter")!=null) b.append(" · can leave up to ").append(s.get("flexAfter")).append(" min later");
  if(s.get("returnBy")!=null) b.append(" · back by ").append(WhenParser.clock(s.get("returnBy")));
  return b.toString();
 }

 private String window(Slots s) {
  Integer before = s.getInt("flexBefore"), after = s.getInt("flexAfter");
  int tol = carpools.getTimeToleranceMinutes();
  if(before==null && after==null) return "±"+tol+" min";
  return (before==null ? tol : before)+" min before to "+(after==null ? tol : after)+" min after";
 }

 private static MatchResult[] otherTimesSameDay(MatchResult[] wider, MatchResult[] matches, LocalDate day) {
  MatchResult[] tmp = new MatchResult[wider.length];
  int n = 0;
  for(MatchResult w:wider) {
   boolean dup = false;
   for(MatchResult m:matches) if(m.getGroupId().equals(w.getGroupId())) dup = true;
   if(!dup && CarpoolManager.parseDeparture(w.getDepartureDateTime()).toLocalDate().equals(day) && n<5) tmp[n++] = w;
  }
  MatchResult[] out = new MatchResult[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 private static int ordinal(String text, int listed) {
  Matcher m = ORDINAL.matcher(text);
  if(!m.find()) return -1;
  if(m.group(1)!=null) return Integer.parseInt(m.group(1))-1;
  if(m.group(3)!=null) { int z = WhenParser.zhNumber(m.group(3)); return z-1; }
  String w = m.group(2).toLowerCase(Locale.ROOT);
  if(w.startsWith("first") || w.equals("1st") || w.equals("pertama")) return 0;
  if(w.startsWith("second") || w.equals("2nd") || w.equals("kedua")) return 1;
  if(w.startsWith("third") || w.equals("3rd") || w.equals("ketiga")) return 2;
  if(w.startsWith("fourth") || w.equals("4th")) return 3;
  return Math.max(0, listed-1); // last / terakhir
 }

 /** The groups leaving at or after this hour (board order kept). */
 private static GroupSummary[] fromHour(GroupSummary[] all, int hour) {
  GroupSummary[] tmp = new GroupSummary[all.length]; int n = 0;
  for(GroupSummary g:all) if(CarpoolManager.parseDeparture(g.departureDateTime()).getHour()>=hour) tmp[n++] = g;
  GroupSummary[] out = new GroupSummary[n];
  for(int i=0;i<n;i++) out[i] = tmp[i];
  return out;
 }

 private static String[] copy(String[] a, int n) { String[] o = new String[n]; for(int i=0;i<n;i++) o[i] = a[i]; return o; }
 private static String nz(String s) { return s==null ? "" : s; }
 private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0))+s.substring(1); }
}
