package com.foodnotfound.service.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * #64 tiny, safe calculator for "what is 2+2" → "2 + 2 = 4." Only digits, + - * / x and brackets
 * are accepted (max 60 characters); nothing is ever evaluated as code.
 */
public final class Arithmetic {
 private Arithmetic() {}
 private static final Pattern QUESTION = Pattern.compile(
  "^\\s*(?:what(?:'s| is)|calculate|compute|how much is|solve|berapa|kira)?\\s*([\\d\\s+\\-*/x×().]{3,60}?)\\s*(?:=|\\?|等于多少|是多少)?\\s*$");
 private static final Pattern HAS_OP = Pattern.compile("\\d\\s*[+\\-*/x×]\\s*[\\d(]");

 /** The arithmetic expression the message asks about, or null. */
 public static String expressionIn(String text) {
  if(text==null) return null;
  Matcher m = QUESTION.matcher(text.toLowerCase().trim());
  if(!m.matches()) return null;
  String e = m.group(1).trim();
  return HAS_OP.matcher(e).find() ? e : null;
 }

 /** "2+2" → "2 + 2 = 4."; null when it can't be computed (e.g. divide by zero, broken brackets). */
 public static String answer(String expr) {
  try {
   String e = expr.replace('x','*').replace('×','*').replaceAll("\\s+", "");
   Parser p = new Parser(e);
   double v = p.expr();
   if(p.pos!=e.length() || Double.isInfinite(v) || Double.isNaN(v)) return null;
   return pretty(e)+" = "+format(v)+".";
  } catch(RuntimeException ex) { return null; }
 }

 private static String pretty(String e) {
  return e.replaceAll("(?<=[\\d)])([+\\-*/])", " $1 ").replace("*", "×").replaceAll("\\s+", " ").trim();
 }

 private static String format(double v) {
  if(v==Math.rint(v) && Math.abs(v)<1e15) return String.valueOf((long)v);
  String s = String.valueOf(Math.round(v*10000)/10000.0);
  return s.endsWith(".0") ? s.substring(0, s.length()-2) : s;
 }

 /** Recursive-descent parser: expr = term (('+'|'-') term)*, term = factor (('*'|'/') factor)*. */
 private static final class Parser {
  final String s; int pos = 0;
  Parser(String s) { this.s = s; }
  double expr() {
   double v = term();
   while(pos<s.length() && (s.charAt(pos)=='+' || s.charAt(pos)=='-')) { char op = s.charAt(pos++); v = op=='+' ? v+term() : v-term(); }
   return v;
  }
  double term() {
   double v = factor();
   while(pos<s.length() && (s.charAt(pos)=='*' || s.charAt(pos)=='/')) {
    char op = s.charAt(pos++);
    double r = factor();
    if(op=='/' && r==0) throw new ArithmeticException("divide by zero");
    v = op=='*' ? v*r : v/r;
   }
   return v;
  }
  double factor() {
   if(pos<s.length() && s.charAt(pos)=='-') { pos++; return -factor(); }
   if(pos<s.length() && s.charAt(pos)=='(') { pos++; double v = expr(); if(pos>=s.length() || s.charAt(pos)!=')') throw new IllegalArgumentException("bracket"); pos++; return v; }
   int start = pos;
   while(pos<s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos)=='.')) pos++;
   if(start==pos) throw new IllegalArgumentException("number expected");
   return Double.parseDouble(s.substring(start, pos));
  }
 }
}
