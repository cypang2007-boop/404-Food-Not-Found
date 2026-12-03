package com.foodnotfound.service.assistant;

/**
 * One assistant reply (contract §5): reply, intent, slots as [key,value] pairs (#96), action buttons,
 * whether the AI wrote the text, and the (possibly new) sessionId.
 */
public class TurnResult {
 public String reply;
 public String intent;
 public String[][] slots = new String[0][];
 public Action[] actions = new Action[0];
 public boolean aiComposed;
 /** Safe reason AI composition failed or was rejected; never includes credentials or provider response bodies. */
 public String aiDiagnostic;
 public String sessionId;
 /** v3: labels of the student's taste notes that really shaped this reply (ranking reasons that cite a note, or a memory reply); [] when none. */
 public String[] usedNotes = new String[0];
 /** v3: 2–4 follow-up prompts chosen by Java for this state; the UI shows them as chips that send the exact text. */
 public String[] suggestions = new String[0];

 /**
  * A button the frontend renders. The app never acts on its own — only the student's click does.
  * join_group (value = groupId, confirm always set) · undo_pref (value = noteId just saved; the UI calls DELETE /api/ai/preferences/{id}) · save_pref ("cuisine=Japanese;maxBudget=25") ·
  * open_maps (url) · fill_search ("cuisine|budget") · fill_carpool ("destination|yyyy-MM-ddTHH:mm|groupSize|pickup|returnBy").
  */
 public static class Action {
  public String type, label, value, confirm;
  public Action(String type, String label, String value) { this(type, label, value, null); }
  public Action(String type, String label, String value, String confirm) {
   this.type = type; this.label = label; this.value = value; this.confirm = confirm;
  }
 }
}
