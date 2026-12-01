package com.foodnotfound.util;

/**
 * #97 hand-written JSON reader + writer, so OUR code never uses the Jackson library.
 * (Spring Boot still uses Jackson internally to turn controller return values into JSON — that is
 * part of the framework, not code we wrote.)
 * Plain arrays only: an object is parallel String[] keys / Value[] values + a count; an array is Value[] + a count.
 *
 * Reader = recursive descent: parseValue() looks at the next character and calls parseObject / parseArray /
 * parseString / parseNumber / a literal (true, false, null). Malformed input → IllegalArgumentException.
 * Writer = quote() for one string + tiny Obj / Arr builders.
 */
public final class JsonText {
 private JsonText() {}

 /** Limits so a hostile or runaway input can't eat the server: nesting depth and total length. */
 public static final int MAX_DEPTH = 64, MAX_LENGTH = 2_000_000;

 public enum Kind { OBJECT, ARRAY, STRING, NUMBER, BOOL, NULL, MISSING }

 /** One JSON value. MISSING = "not there" (asked for a key/index that doesn't exist) — never null, so chains are safe. */
 public static final class Value {
  private final Kind kind;
  private final String text;      // STRING: the decoded text; NUMBER: the number exactly as written
  private final boolean bool;
  private String[] keys;          // OBJECT
  private Value[] items;          // OBJECT values / ARRAY items
  private int count;

  private Value(Kind kind, String text, boolean bool) { this.kind=kind; this.text=text; this.bool=bool; }
  public static final Value MISSING = new Value(Kind.MISSING, null, false);
  public static final Value NULL = new Value(Kind.NULL, null, false);
  static Value string(String s) { return new Value(Kind.STRING, s, false); }
  static Value number(String raw) { return new Value(Kind.NUMBER, raw, false); }
  static Value bool(boolean b) { return new Value(Kind.BOOL, null, b); }
  static Value object() { Value v = new Value(Kind.OBJECT, null, false); v.keys=new String[4]; v.items=new Value[4]; return v; }
  static Value array() { Value v = new Value(Kind.ARRAY, null, false); v.items=new Value[4]; return v; }

  public Kind kind() { return kind; }
  public boolean isMissing() { return kind==Kind.MISSING; }
  public boolean isNull() { return kind==Kind.NULL; }
  /** Missing or null — "no usable value". */
  public boolean isAbsent() { return kind==Kind.MISSING || kind==Kind.NULL; }
  public boolean isObject() { return kind==Kind.OBJECT; }
  public boolean isArray() { return kind==Kind.ARRAY; }
  public boolean isString() { return kind==Kind.STRING; }
  public boolean isNumber() { return kind==Kind.NUMBER; }
  public boolean isBool() { return kind==Kind.BOOL; }
  /** A number written without '.', 'e' or 'E' (e.g. 4, -12). */
  public boolean isIntegral() { return kind==Kind.NUMBER && text.indexOf('.')<0 && text.indexOf('e')<0 && text.indexOf('E')<0; }

  /** Number of keys (object) or items (array); 0 for anything else. */
  public int size() { return kind==Kind.OBJECT || kind==Kind.ARRAY ? count : 0; }
  public String keyAt(int i) { return kind==Kind.OBJECT && i>=0 && i<count ? keys[i] : null; }

  /** Object member, or MISSING. */
  public Value get(String key) {
   if(kind!=Kind.OBJECT || key==null) return MISSING;
   for(int i=0;i<count;i++) if(keys[i].equals(key)) return items[i];
   return MISSING;
  }
  /** Array item (or i-th object value), or MISSING. */
  public Value at(int i) { return (kind==Kind.ARRAY || kind==Kind.OBJECT) && i>=0 && i<count ? items[i] : MISSING; }

  /** Path helper: path("choices[0].message.content"). Any step that isn't there → MISSING. */
  public Value path(String path) {
   Value cur = this;
   int i = 0, n = path.length();
   while(i<n && !cur.isMissing()) {
    char c = path.charAt(i);
    if(c=='.') { i++; continue; }
    if(c=='[') {
     int close = path.indexOf(']', i);
     if(close<0) throw new IllegalArgumentException("Bad path: "+path);
     cur = cur.at(Integer.parseInt(path.substring(i+1, close).trim()));
     i = close+1;
    } else {
     int end = i;
     while(end<n && path.charAt(end)!='.' && path.charAt(end)!='[') end++;
     cur = cur.get(path.substring(i, end));
     i = end;
    }
   }
   return cur;
  }

  /** Text form: a string's text, a number as written, "true"/"false", "null"; "" for objects, arrays and MISSING. */
  public String text() {
   switch(kind) {
    case STRING: case NUMBER: return text;
    case BOOL: return bool ? "true" : "false";
    case NULL: return "null";
    default: return "";
   }
  }
  /** text(), but `fallback` when the value is null or missing. */
  public String text(String fallback) { return isAbsent() ? fallback : text(); }

  /** Whole number (also "12" written as a string), else `fallback`. 4.5 is not a whole number. */
  public int asInt(int fallback) {
   if(kind!=Kind.NUMBER && kind!=Kind.STRING) return fallback;
   try { return Integer.parseInt(text.trim()); } catch(NumberFormatException e) { return fallback; }
  }
  public int asInt() { return asInt(0); }
  /** Any number (also written as a string), else `fallback`. */
  public double asDouble(double fallback) {
   if(kind!=Kind.NUMBER && kind!=Kind.STRING) return fallback;
   try { double d = Double.parseDouble(text.trim()); return Double.isFinite(d) ? d : fallback; } catch(NumberFormatException e) { return fallback; }
  }
  /** true/false, the strings "true"/"false", or a number (non-zero = true); otherwise `fallback`. */
  public boolean asBool(boolean fallback) {
   if(kind==Kind.BOOL) return bool;
   if(kind==Kind.STRING) { String t = text.trim(); if(t.equalsIgnoreCase("true")) return true; if(t.equalsIgnoreCase("false")) return false; return fallback; }
   if(kind==Kind.NUMBER) return asDouble(0)!=0;
   return fallback;
  }

  // --- building while parsing (arrays grow by doubling, like the managers' fixed arrays but unbounded up to MAX_LENGTH) ---
  void put(String key, Value v) {
   for(int i=0;i<count;i++) if(keys[i].equals(key)) { items[i]=v; return; } // duplicate key: the last one wins
   if(count==items.length) { keys=grow(keys); items=grow(items); }
   keys[count]=key; items[count]=v; count++;
  }
  void add(Value v) {
   if(count==items.length) items=grow(items);
   items[count++]=v;
  }
  private static String[] grow(String[] a) { String[] b = new String[a.length*2]; for(int i=0;i<a.length;i++) b[i]=a[i]; return b; }
  private static Value[] grow(Value[] a) { Value[] b = new Value[a.length*2]; for(int i=0;i<a.length;i++) b[i]=a[i]; return b; }

  /** Writes the value back as compact JSON. */
  @Override public String toString() {
   switch(kind) {
    case STRING: return quote(text);
    case NUMBER: return text;
    case BOOL: return bool ? "true" : "false";
    case OBJECT: {
     StringBuilder sb = new StringBuilder("{");
     for(int i=0;i<count;i++) { if(i>0) sb.append(','); sb.append(quote(keys[i])).append(':').append(items[i]); }
     return sb.append('}').toString();
    }
    case ARRAY: {
     StringBuilder sb = new StringBuilder("[");
     for(int i=0;i<count;i++) { if(i>0) sb.append(','); sb.append(items[i]); }
     return sb.append(']').toString();
    }
    default: return "null";
   }
  }
 }

 // ======================= reader =======================
 /** Parses one complete JSON document. Throws IllegalArgumentException (with the position) when it is not valid JSON. */
 public static Value parse(String json) {
  if(json==null) throw new IllegalArgumentException("No JSON text");
  if(json.length()>MAX_LENGTH) throw new IllegalArgumentException("JSON text is too long");
  Reader r = new Reader(json);
  r.skipSpace();
  Value v = r.parseValue(0);
  r.skipSpace();
  if(r.pos<json.length()) throw r.error("Unexpected text after the JSON value");
  return v;
 }

 /** parse() that returns null instead of throwing (for AI replies that may not be JSON at all). */
 public static Value parseOrNull(String json) {
  try { return parse(json); } catch(IllegalArgumentException e) { return null; }
 }

 /**
  * For AI replies: the model sometimes wraps its JSON in a sentence ("Here you go: {...} Hope that helps").
  * Parses the whole text if it is valid JSON, otherwise the first balanced {...} object in it
  * (braces inside strings are skipped). Null when there is no usable object.
  */
 public static Value parseObjectLenient(String text) {
  if(text==null) return null;
  Value whole = parseOrNull(text);
  if(whole!=null) return whole;
  int start = text.indexOf('{');
  while(start>=0) {
   int depth = 0; boolean inString = false;
   for(int i=start;i<text.length();i++) {
    char c = text.charAt(i);
    if(inString) { if(c=='\\') i++; else if(c=='"') inString = false; continue; }
    if(c=='"') inString = true;
    else if(c=='{') depth++;
    else if(c=='}' && --depth==0) {
     Value v = parseOrNull(text.substring(start, i+1));
     if(v!=null) return v;
     break;
    }
   }
   start = text.indexOf('{', start+1);
  }
  return null;
 }

 private static final class Reader {
  private final String s;
  private int pos = 0;
  Reader(String s) { this.s = s; }

  IllegalArgumentException error(String what) { return new IllegalArgumentException(what+" at position "+pos); }

  void skipSpace() {
   while(pos<s.length()) {
    char c = s.charAt(pos);
    if(c==' ' || c=='\t' || c=='\n' || c=='\r') pos++; else break;
   }
  }

  Value parseValue(int depth) {
   if(pos>=s.length()) throw error("Unexpected end of JSON");
   char c = s.charAt(pos);
   if((c=='{' || c=='[') && depth>=MAX_DEPTH) throw error("JSON is nested too deeply"); // at most MAX_DEPTH objects/arrays inside each other
   if(c=='{') return parseObject(depth+1);
   if(c=='[') return parseArray(depth+1);
   if(c=='"') return Value.string(parseString());
   if(c=='-' || (c>='0' && c<='9')) return Value.number(parseNumber());
   if(s.startsWith("true", pos)) { pos+=4; return Value.bool(true); }
   if(s.startsWith("false", pos)) { pos+=5; return Value.bool(false); }
   if(s.startsWith("null", pos)) { pos+=4; return Value.NULL; }
   throw error("Unexpected character '"+c+"'");
  }

  Value parseObject(int depth) {
   Value obj = Value.object();
   pos++; // {
   skipSpace();
   if(pos<s.length() && s.charAt(pos)=='}') { pos++; return obj; }
   while(true) {
    skipSpace();
    if(pos>=s.length() || s.charAt(pos)!='"') throw error("Expected a \"key\" in the object");
    String key = parseString();
    skipSpace();
    if(pos>=s.length() || s.charAt(pos)!=':') throw error("Expected ':' after the key");
    pos++;
    skipSpace();
    obj.put(key, parseValue(depth));
    skipSpace();
    if(pos>=s.length()) throw error("Unclosed object");
    char c = s.charAt(pos++);
    if(c=='}') return obj;
    if(c!=',') { pos--; throw error("Expected ',' or '}' in the object"); }
   }
  }

  Value parseArray(int depth) {
   Value arr = Value.array();
   pos++; // [
   skipSpace();
   if(pos<s.length() && s.charAt(pos)==']') { pos++; return arr; }
   while(true) {
    skipSpace();
    arr.add(parseValue(depth));
    skipSpace();
    if(pos>=s.length()) throw error("Unclosed array");
    char c = s.charAt(pos++);
    if(c==']') return arr;
    if(c!=',') { pos--; throw error("Expected ',' or ']' in the array"); }
   }
  }

  /** "..." with escapes \" \\ \/ \b \f \n \r \t and backslash-u + 4 hex digits; a surrogate pair (emoji) must come as two escapes. */
  String parseString() {
   pos++; // opening quote
   StringBuilder sb = new StringBuilder();
   while(true) {
    if(pos>=s.length()) throw error("Unclosed string");
    char c = s.charAt(pos++);
    if(c=='"') return sb.toString();
    if(c<0x20) { pos--; throw error("Control character inside a string (use \\n, \\t ...)"); }
    if(c!='\\') { sb.append(c); continue; }
    if(pos>=s.length()) throw error("Unfinished escape");
    char e = s.charAt(pos++);
    switch(e) {
     case '"': sb.append('"'); break;
     case '\\': sb.append('\\'); break;
     case '/': sb.append('/'); break;
     case 'b': sb.append('\b'); break;
     case 'f': sb.append('\f'); break;
     case 'n': sb.append('\n'); break;
     case 'r': sb.append('\r'); break;
     case 't': sb.append('\t'); break;
     case 'u': {
      char u = hex4();
      if(Character.isHighSurrogate(u)) { // must be followed by \\u + a low surrogate
       if(!s.startsWith("\\u", pos)) throw error("Unpaired surrogate in \\u escape");
       pos+=2;
       char low = hex4();
       if(!Character.isLowSurrogate(low)) throw error("Unpaired surrogate in \\u escape");
       sb.append(u).append(low);
      } else if(Character.isLowSurrogate(u)) throw error("Unpaired surrogate in \\u escape");
      else sb.append(u);
      break;
     }
     default: pos--; throw error("Unknown escape \\"+e);
    }
   }
  }

  private char hex4() {
   if(pos+4>s.length()) throw error("Unfinished \\u escape");
   int v = 0;
   for(int i=0;i<4;i++) {
    int d = Character.digit(s.charAt(pos+i), 16);
    if(d<0) throw error("Bad hex digit in \\u escape");
    v = v*16+d;
   }
   pos+=4;
   return (char) v;
  }

  /** JSON number grammar: -? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?  — returned exactly as written. */
  String parseNumber() {
   int start = pos;
   if(s.charAt(pos)=='-') pos++;
   if(pos>=s.length()) throw error("Bad number");
   if(s.charAt(pos)=='0') pos++;
   else if(s.charAt(pos)>='1' && s.charAt(pos)<='9') digitsAhead();
   else throw error("Bad number");
   if(pos<s.length() && s.charAt(pos)=='.') {
    pos++;
    if(!digitsAhead()) throw error("Digits expected after '.'");
   }
   if(pos<s.length() && (s.charAt(pos)=='e' || s.charAt(pos)=='E')) {
    pos++;
    if(pos<s.length() && (s.charAt(pos)=='+' || s.charAt(pos)=='-')) pos++;
    if(!digitsAhead()) throw error("Digits expected in the exponent");
   }
   if(pos<s.length() && s.charAt(pos)>='0' && s.charAt(pos)<='9') throw error("Leading zeros are not allowed");
   return s.substring(start, pos);
  }

  private boolean digitsAhead() {
   int start = pos;
   while(pos<s.length() && s.charAt(pos)>='0' && s.charAt(pos)<='9') pos++;
   return pos>start;
  }
 }

 // ======================= writer =======================
 /** A JSON string literal: "..." with quotes, backslash, control characters and U+2028/U+2029 escaped. null → null. */
 public static String quote(String s) {
  if(s==null) return "null";
  StringBuilder sb = new StringBuilder(s.length()+2).append('"');
  for(int i=0;i<s.length();i++) {
   char c = s.charAt(i);
   switch(c) {
    case '"': sb.append("\\\""); break;
    case '\\': sb.append("\\\\"); break;
    case '\n': sb.append("\\n"); break;
    case '\r': sb.append("\\r"); break;
    case '\t': sb.append("\\t"); break;
    case '\b': sb.append("\\b"); break;
    case '\f': sb.append("\\f"); break;
    default:
     // other control chars, and the two line separators that break JavaScript string literals
     if(c<0x20 || c==' ' || c==' ') sb.append(String.format("\\u%04x", (int) c));
     else sb.append(c);
   }
  }
  return sb.append('"').toString();
 }

 /** Tiny object builder: new JsonText.Obj().put("a","x").put("n",3).toString() → {"a":"x","n":3}. */
 public static final class Obj {
  private final StringBuilder sb = new StringBuilder("{");
  private boolean first = true;
  private Obj key(String k) { if(!first) sb.append(','); first=false; sb.append(quote(k)).append(':'); return this; }
  public Obj put(String k, String v) { key(k).sb.append(quote(v)); return this; }
  public Obj put(String k, long v) { key(k).sb.append(v); return this; }
  public Obj put(String k, double v) { key(k).sb.append(Double.isFinite(v) ? Double.toString(v) : "null"); return this; }
  public Obj put(String k, boolean v) { key(k).sb.append(v); return this; }
  /** Boolean that may be null (written as null). */
  public Obj put(String k, Boolean v) { key(k).sb.append(v==null ? "null" : v.toString()); return this; }
  /** Already-built JSON (an Obj, an Arr, or a raw literal). */
  public Obj putRaw(String k, String json) { key(k).sb.append(json==null ? "null" : json); return this; }
  public Obj put(String k, Obj v) { return putRaw(k, v==null ? null : v.toString()); }
  public Obj put(String k, Arr v) { return putRaw(k, v==null ? null : v.toString()); }
  /** Same as put(k, v) but the key is left out entirely when v is null ("nulls omitted"). */
  public Obj putIfNotNull(String k, String v) { return v==null ? this : put(k, v); }
  @Override public String toString() { return sb+"}"; }
 }

 /** Tiny array builder. */
 public static final class Arr {
  private final StringBuilder sb = new StringBuilder("[");
  private boolean first = true;
  private Arr sep() { if(!first) sb.append(','); first=false; return this; }
  public Arr add(String v) { sep().sb.append(quote(v)); return this; }
  public Arr add(long v) { sep().sb.append(v); return this; }
  public Arr add(Obj v) { sep().sb.append(v==null ? "null" : v.toString()); return this; }
  public Arr addRaw(String json) { sep().sb.append(json==null ? "null" : json); return this; }
  @Override public String toString() { return sb+"]"; }
 }
}
