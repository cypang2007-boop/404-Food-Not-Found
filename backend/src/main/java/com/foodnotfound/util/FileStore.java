package com.foodnotfound.util;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Minimal TXT persistence helper. Pipe-delimited lines; no Java Collections. */
public final class FileStore {
 private FileStore() {}

 public static String[] readLines(Path file) {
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

 public static void writeLines(Path file, String[] lines) {
  try {
   if(file.getParent()!=null) Files.createDirectories(file.getParent());
   StringBuilder sb = new StringBuilder();
   for(String line:lines) if(line!=null) sb.append(line).append(System.lineSeparator());
   Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
  } catch(IOException e) { throw new IllegalStateException("Could not save data file: "+file, e); }
 }

 public static void appendLine(Path file, String line) {
  try {
   if(file.getParent()!=null) Files.createDirectories(file.getParent());
   Files.write(file, (line+System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  } catch(IOException e) { throw new IllegalStateException("Could not append to data file: "+file, e); }
 }
}
