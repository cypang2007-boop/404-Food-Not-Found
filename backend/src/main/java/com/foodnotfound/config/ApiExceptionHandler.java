package com.foodnotfound.config;
import com.foodnotfound.model.ErrorResponse;
import com.foodnotfound.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.nio.charset.StandardCharsets;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * #49 every endpoint answers errors as {"error","code",...} and never leaks a stack trace.
 * No controller declares its own @ExceptionHandler, so this class shapes every error.
 * #97 the body is written by ErrorResponse.toJson() (our util.JsonText), sent as a String with
 * Content-Type application/json — no Jackson annotation or class is used in our code.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
 private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

 @ExceptionHandler(CarpoolException.class)
 public ResponseEntity<String> carpool(CarpoolException e) {
  HttpStatus status =
   e instanceof AuthException ? HttpStatus.UNAUTHORIZED :
   e instanceof ForbiddenException ? HttpStatus.FORBIDDEN :
   e instanceof NotFoundException ? HttpStatus.NOT_FOUND :
   e instanceof ConflictException ? HttpStatus.CONFLICT :
   e instanceof PersonalInfoException ? HttpStatus.UNPROCESSABLE_ENTITY :
   e instanceof RateLimitedException ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_REQUEST;
  if(e instanceof CodeExpiredException) status = HttpStatus.GONE;                  // #18 410
  if(e instanceof EmailFailedException) status = HttpStatus.SERVICE_UNAVAILABLE;   // #18 503
  ResponseEntity<String> out = json(status, new ErrorResponse(e.getMessage(), e.getCode(), e.getGroupId(), e.getMatches(),
   e.getTriesLeft(), e.getRetryAfterSeconds()));
  if(e.getRetryAfterSeconds()==null) return out;
  return ResponseEntity.status(status).headers(out.getHeaders()).header("Retry-After", String.valueOf(e.getRetryAfterSeconds())).body(out.getBody());
 }

 @ExceptionHandler(IllegalArgumentException.class)
 public ResponseEntity<String> badRequest(IllegalArgumentException e) {
  return error(HttpStatus.BAD_REQUEST, e.getMessage(), "BAD_REQUEST");
 }

 /** Malformed JSON, missing body, or a wrong type such as 4.5 for a whole number (#44). */
 @ExceptionHandler(HttpMessageNotReadableException.class)
 public ResponseEntity<String> unreadable(HttpMessageNotReadableException e) {
  // only a real type mismatch (4.5 for an int, "abc" for a number) names the field; broken JSON is MALFORMED_JSON
  Throwable mi = findByClassName(e.getCause(), "MismatchedInputException");
  String field = mi==null ? null : lastFieldName(String.valueOf(call(mi, "getPathReference")));
  if(field!=null) {
   Object t = call(mi, "getTargetType");
   boolean whole = t==int.class || t==Integer.class || t==long.class || t==Long.class;
   return error(HttpStatus.BAD_REQUEST, "Field '"+field+"' "+(whole ? "must be a whole number, e.g. 4" : "has the wrong type"), "INVALID_FIELD");
  }
  String msg = e.getMessage()!=null && e.getMessage().startsWith("Required request body is missing")
   ? "Request body is required (send {} if there is nothing to add)" : "Request body is not valid JSON";
  return error(HttpStatus.BAD_REQUEST, msg, "MALFORMED_JSON");
 }

 @ExceptionHandler(MissingServletRequestParameterException.class)
 public ResponseEntity<String> missingParam(MissingServletRequestParameterException e) {
  return error(HttpStatus.BAD_REQUEST, "Missing parameter: "+e.getParameterName(), "MISSING_PARAM");
 }

 @ExceptionHandler(MissingRequestHeaderException.class)
 public ResponseEntity<String> missingHeader(MissingRequestHeaderException e) {
  return error(HttpStatus.BAD_REQUEST, "Missing header: "+e.getHeaderName(), "MISSING_HEADER");
 }

 @ExceptionHandler(MethodArgumentTypeMismatchException.class)
 public ResponseEntity<String> typeMismatch(MethodArgumentTypeMismatchException e) {
  return error(HttpStatus.BAD_REQUEST, "Parameter '"+e.getName()+"' has the wrong type", "INVALID_PARAM");
 }

 @ExceptionHandler(NoResourceFoundException.class)
 public ResponseEntity<String> noRoute(NoResourceFoundException e) {
  return error(HttpStatus.NOT_FOUND, "No such endpoint: /"+e.getResourcePath(), "NOT_FOUND");
 }

 @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
 public ResponseEntity<String> method(HttpRequestMethodNotSupportedException e) {
  return error(HttpStatus.METHOD_NOT_ALLOWED, "Method "+e.getMethod()+" is not allowed here", "METHOD_NOT_ALLOWED");
 }

 @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
 public ResponseEntity<String> mediaType(HttpMediaTypeNotSupportedException e) {
  return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send JSON with Content-Type: application/json", "UNSUPPORTED_MEDIA_TYPE");
 }

 @ExceptionHandler(Exception.class)
 public ResponseEntity<String> unexpected(Exception e) {
  if(e instanceof org.springframework.web.ErrorResponse er) // other Spring MVC errors keep their status
   return error(HttpStatus.valueOf(er.getStatusCode().value()), "Request could not be processed", "BAD_REQUEST");
  log.error("Unexpected error", e);
  return error(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side — please try again", "INTERNAL_ERROR");
 }

 private static ResponseEntity<String> error(HttpStatus s, String msg, String code) {
  return json(s, new ErrorResponse(msg, code));
 }

 /** #97 the JSON text is ours (ErrorResponse.toJson); Spring just sends the String. */
 private static ResponseEntity<String> json(HttpStatus s, ErrorResponse body) {
  return ResponseEntity.status(s).contentType(new MediaType("application", "json", StandardCharsets.UTF_8)).body(body.toJson());
 }

 /**
  * #97 without importing Jackson: walk the cause chain and each cause's class hierarchy looking for a class
  * with this simple name (Jackson's MismatchedInputException and its subclasses such as InvalidFormatException).
  */
 static Throwable findByClassName(Throwable e, String simpleName) {
  int guard = 0;
  for(Throwable c = e; c!=null && guard<20; c = c.getCause(), guard++)
   for(Class<?> k = c.getClass(); k!=null; k = k.getSuperclass())
    if(k.getSimpleName().equals(simpleName)) return c;
  return null;
 }

 /** Calls a public no-argument method by name (getPathReference / getTargetType); null if it isn't there. */
 private static Object call(Object target, String method) {
  try { return target.getClass().getMethod(method).invoke(target); } catch(ReflectiveOperationException | RuntimeException ex) { return null; }
 }

 /** The last property in a path like com.foodnotfound.model.CarpoolRequest["preferredGroupSize"]; null for [0] or no path. */
 static String lastFieldName(String pathReference) {
  if(pathReference==null || !pathReference.endsWith("\"]")) return null;
  int start = pathReference.lastIndexOf("[\"");
  return start<0 ? null : pathReference.substring(start+2, pathReference.length()-2);
 }
}
