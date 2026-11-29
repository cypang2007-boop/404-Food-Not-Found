package com.foodnotfound.service.assistant;

import com.foodnotfound.model.FareEstimate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Final browser check: when the AI times out, the Java ride list is the reply — it must follow the student's language. */
class BoardListLanguageTest {

 @Test void languageCodeFollowsTheCurrentMessage() {
  assertEquals("ms", CarpoolSpecialist.langCode("esok ada siapa nak pergi?"));
  assertEquals("zh", CarpoolSpecialist.langCode("明天有谁去？"));
  assertEquals("en", CarpoolSpecialist.langCode("who's going out tomorrow?"));
 }

 @Test void dayWordsSeatsAndFareAreTranslatedWithTheSameNumbers() {
  assertEquals("Esok 12:30 pm", CarpoolSpecialist.dayWords("Tomorrow 12:30 pm", "ms"));
  assertEquals("今晚 8:00 pm", CarpoolSpecialist.dayWords("Tonight 8:00 pm", "zh"));
  assertEquals("Wed 2 Dec, 7:00 pm", CarpoolSpecialist.dayWords("Wed 2 Dec, 7:00 pm", "ms"));
  assertEquals("tinggal 1 tempat", CarpoolSpecialist.seats(1, "ms"));
  assertEquals("已满", CarpoolSpecialist.seats(0, "zh"));
  assertEquals("1 seat left", CarpoolSpecialist.seats(1, "en"));
  FareEstimate f = new FareEstimate(6, 11, 15, 3, 4, 4, "≈ RM 3–4 each if 4 share (estimate)", 1, 11, 15, "x");
  assertEquals("≈ RM 3–4 seorang kalau 4 orang kongsi (anggaran)", CarpoolSpecialist.fareLabel(f, "ms"));
  assertEquals("4 人分摊每人约 RM 3–4（估价）", CarpoolSpecialist.fareLabel(f, "zh"));
  assertEquals(f.label(), CarpoolSpecialist.fareLabel(f, "en"));
 }
}
