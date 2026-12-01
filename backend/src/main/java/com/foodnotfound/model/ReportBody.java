package com.foodnotfound.model;
/** #17 POST /{id}/report body: who/which message (both optional) and why (3–300 chars). */
public class ReportBody {
 private String userId, reportedUserId, messageId, reason;
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getReportedUserId(){return reportedUserId;} public void setReportedUserId(String v){reportedUserId=v;}
 public String getMessageId(){return messageId;} public void setMessageId(String v){messageId=v;}
 public String getReason(){return reason;} public void setReason(String v){reason=v;}
}
