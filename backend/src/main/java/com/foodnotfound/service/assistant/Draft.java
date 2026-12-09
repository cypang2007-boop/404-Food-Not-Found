package com.foodnotfound.service.assistant;

/**
 * What a specialist hands to the ReplyComposer: the deterministic Java reply (always correct, used
 * whenever AI is off or its text fails the grounding gate), the verified data the AI may paraphrase,
 * and the buttons. Specialists never call the AI themselves (#65: at most one AI call per turn).
 */
public class Draft {
 String fallback;          // Java-written reply
 String data;              // verified facts for the AI (null = don't compose, use fallback)
 String instruction;       // what the AI should do with the data
 int maxWords = 120;
 String mustMention;       // e.g. the top match's destination area — the AI reply must keep it (never an ID)
 boolean noPick;           // #53 only "other times" groups: the AI may not call anything a pick/match
 boolean javaOnly;         // an exact answer (a sum, the clock): never sent to the AI to re-word
 boolean javaWhenEnglish;  // #65 the Java text is already complete in English → skip the AI call (saves ~5–8 s)
 String suffix = "";       // Java text always appended after the reply (join rule, sign-in hint)
 String[] listed;          // #61 group IDs shown, in display order (null = keep the previous list)
 String[] usedNotes;       // v3 labels of the taste notes that influenced this reply (null = none)
 String[] suggestions;     // v3 follow-up chips chosen by the specialist (null = Suggestions picks from the state)
 String aiDiagnostic;      // safe reason a Java fallback was used instead of AI composition
 private TurnResult.Action[] actions = new TurnResult.Action[6];
 private int actionCount = 0;

 static Draft text(String fallback) { Draft d = new Draft(); d.fallback = fallback; return d; }

 Draft compose(String data, String instruction) { this.data = data; this.instruction = instruction; return this; }

 Draft action(TurnResult.Action a) {
  if(a==null) return this;
  if(actionCount==actions.length) { // grow the plain array
   TurnResult.Action[] bigger = new TurnResult.Action[actions.length*2];
   for(int i=0;i<actionCount;i++) bigger[i] = actions[i];
   actions = bigger;
  }
  actions[actionCount++] = a;
  return this;
 }

 /** True when a button of this type is already on the reply. */
 boolean has(String type) {
  for(int i=0;i<actionCount;i++) if(actions[i].type.equals(type)) return true;
  return false;
 }

 TurnResult.Action[] actions() {
  TurnResult.Action[] out = new TurnResult.Action[actionCount];
  for(int i=0;i<actionCount;i++) out[i] = actions[i];
  return out;
 }
}
