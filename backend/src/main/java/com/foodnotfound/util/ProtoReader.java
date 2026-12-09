package com.foodnotfound.util;

import java.nio.charset.StandardCharsets;

/**
 * A tiny reader for Protocol Buffers, the binary format of the official GTFS Realtime feeds.
 * Written by hand (no new library, course rule): a message is a list of fields, and each field starts with a
 * "key" = field number * 8 + wire type. Wire types used by GTFS Realtime:
 *   0 = varint (whole numbers), 1 = 8-byte double, 2 = length-delimited (text or an inner message), 5 = 4-byte float.
 * Unknown fields are skipped, so a newer feed still reads.
 *
 * Usage: while (r.next()) { switch (r.field()) { case 1 -> ...; } }
 */
public final class ProtoReader {
 private final byte[] buf;
 private int pos;
 private final int end;
 private int field, wire;
 private long varint;
 private int lenStart, lenEnd;
 private double fixedValue;

 /** Precondition: buf != null and 0 <= from <= to <= buf.length. */
 public ProtoReader(byte[] buf, int from, int to) {
  if (buf == null || from < 0 || to > buf.length || from > to) throw new BrokenFeedException("Bad buffer range");
  this.buf = buf; this.pos = from; this.end = to;
 }
 public ProtoReader(byte[] buf) { this(buf, 0, buf == null ? 0 : buf.length); }

 /**
  * Moves to the next field.
  * Postcondition: true and field()/wire() describe it, or false at the end. Throws BrokenFeedException on
  * a broken message (so a damaged download is rejected as a whole, never half-read).
  */
 public boolean next() {
  if (pos >= end) return false;
  long key = readVarint();
  field = (int) (key >>> 3);
  wire = (int) (key & 7);
  switch (wire) {
   case 0 -> varint = readVarint();
   case 1 -> { need(8); fixedValue = Double.longBitsToDouble(littleEndian(8)); }
   case 5 -> { need(4); fixedValue = Float.intBitsToFloat((int) littleEndian(4)); }
   case 2 -> {
    long len = readVarint();
    if (len < 0 || len > end - pos) throw new BrokenFeedException("Field longer than the message");
    lenStart = pos; lenEnd = pos + (int) len; pos = lenEnd;
   }
   default -> throw new BrokenFeedException("Unsupported wire type " + wire);
  }
  return true;
 }

 public int field() { return field; }
 public int wire() { return wire; }
 /** A varint field as a long (wire type 0). */
 public long asLong() { return varint; }
 /** A double (wire 1) or float (wire 5) field. */
 public double asDouble() { return fixedValue; }
 /** A text field (wire type 2), UTF-8. */
 public String asText() { return new String(buf, lenStart, lenEnd - lenStart, StandardCharsets.UTF_8); }
 /** An inner message (wire type 2), read with its own reader. */
 public ProtoReader asMessage() { return new ProtoReader(buf, lenStart, lenEnd); }

 private long readVarint() {
  long result = 0;
  for (int shift = 0; shift < 64; shift += 7) {
   if (pos >= end) throw new BrokenFeedException("Message ends inside a number");
   int b = buf[pos++] & 0xFF;
   result |= (long) (b & 0x7F) << shift;
   if (b < 0x80) return result;
  }
  throw new BrokenFeedException("Number too long");
 }
 private void need(int n) { if (end - pos < n) throw new BrokenFeedException("Message ends inside a value"); }
 private long littleEndian(int n) {
  long v = 0;
  for (int i = 0; i < n; i++) v |= (long) (buf[pos + i] & 0xFF) << (8 * i);
  pos += n;
  return v;
 }
}
