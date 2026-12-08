package com.foodnotfound.util;

/**
 * The live bus feed (GTFS Realtime, protobuf) is damaged or cut off: a field longer than the message, a number
 * that never ends, an unknown wire type. ProtoReader throws it; GtfsRealtimeFeed catches it, keeps the buses read
 * before the damage and tells the page "live data unavailable" instead of crashing.
 */
public class BrokenFeedException extends RuntimeException {
 private static final long serialVersionUID = 1L;
 public BrokenFeedException(String message) { super(message); }
}
