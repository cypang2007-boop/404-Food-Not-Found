package com.foodnotfound.util;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Minimal TXT persistence helper. Pipe-delimited lines; no Java Collections.
 * #43 fields are escaped (\\ \p \n \r) so pipes/newlines in chat can't corrupt a line.
 * #47 full rewrites are atomic (temp file + move). #48 one class-level lock serialises file access.
 */
public final class FileStore {
 private FileStore() {}

 public static synchronized String[] readLines(Path file) {
  if(!Files.exists(file)) return new String[0];
  try {
   String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
   if(content.isBlank()) return new String[0];
   String[] raw = content.split("\\R");
   int n=0; for(String l:raw) if(!l.isBlank()) n++;
   String[] lines = new String[n]; int i=0;
   for(String l:raw) if(!l.isBlank()) lines[i++]=l.trim();
   return lines;
  } catch(IOException e) { throw new IllegalStateException("Could not read data file: "+file, e); }
 }

 /** #47 write a temp file first, then swap it in, so a crash never leaves half a file. */
 public static synchronized void writeLines(Path file, String[] lines) {
  try {
   if(file.getParent()!=null) Files.createDirectories(file.getParent());
   StringBuilder sb = new StringBuilder();
   for(String line:lines) if(line!=null) sb.append(line).append(System.lineSeparator());
   Path tmp = file.resolveSibling(file.getFileName()+".tmp");
   Files.write(tmp, sb.toString().getBytes(StandardCharsets.UTF_8));
   try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
   catch(AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
  } catch(IOException e) { throw new IllegalStateException("Could not save data file: "+file, e); }
 }

 public static synchronized void appendLine(Path file, String line) {
  try {
   if(file.getParent()!=null) Files.createDirectories(file.getParent());
   Files.write(file, (line+System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  } catch(IOException e) { throw new IllegalStateException("Could not append to data file: "+file, e); }
 }

 // --- #43 field escaping ---
 public static String escape(String s) {
  if(s==null) return "";
  StringBuilder b = new StringBuilder(s.length()+8);
  for(int i=0;i<s.length();i++) {
   char c = s.charAt(i);
   if(c=='\\') b.append("\\\\");
   else if(c=='|') b.append("\\p");
   else if(c=='\n') b.append("\\n");
   else if(c=='\r') b.append("\\r");
   else b.append(c);
  }
  return b.toString();
 }

 /** Reverses escape(). Unknown sequences are kept as-is so legacy (unescaped) lines still load. */
 public static String unescape(String s) {
  if(s==null || s.indexOf('\\')<0) return s;
  StringBuilder b = new StringBuilder(s.length());
  for(int i=0;i<s.length();i++) {
   char c = s.charAt(i);
   if(c=='\\' && i+1<s.length()) {
    char n = s.charAt(i+1);
    if(n=='\\') { b.append('\\'); i++; continue; }
    if(n=='p') { b.append('|'); i++; continue; }
    if(n=='n') { b.append('\n'); i++; continue; }
    if(n=='r') { b.append('\r'); i++; continue; }
   }
   b.append(c);
  }
  return b.toString();
 }

 /** Escapes every field and joins them with '|'. */
 public static String joinFields(String... fields) {
  StringBuilder b = new StringBuilder();
  for(int i=0;i<fields.length;i++) { if(i>0) b.append('|'); b.append(escape(fields[i])); }
  return b.toString();
 }

 /** Splits on '|' (a real pipe inside a value is stored as \p) and unescapes each field. */
 public static String[] splitFields(String line) {
  String[] f = line.split("\\|", -1);
  for(int i=0;i<f.length;i++) f[i]=unescape(f[i]);
  return f;
 }
}
