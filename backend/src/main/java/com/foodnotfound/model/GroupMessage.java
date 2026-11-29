package com.foodnotfound.model;
/** Chat message. type USER|SYSTEM (#33); flagged + flagReasons from local moderation (#20). */
public class GroupMessage {
 private String messageId, groupId, senderId, text, sentAt, type="USER";
 private boolean flagged;
 private String[] flagReasons = new String[0];
 public String getMessageId(){return messageId;} public void setMessageId(String v){messageId=v;}
 public String getGroupId(){return groupId;} public void setGroupId(String v){groupId=v;}
 public String getSenderId(){return senderId;} public void setSenderId(String v){senderId=v;}
 public String getText(){return text;} public void setText(String v){text=v;}
 public String getSentAt(){return sentAt;} public void setSentAt(String v){sentAt=v;}
 public String getType(){return type;} public void setType(String v){type=v;}
 public boolean isFlagged(){return flagged;} public void setFlagged(boolean v){flagged=v;}
 public String[] getFlagReasons(){return flagReasons;} public void setFlagReasons(String[] v){flagReasons=v==null?new String[0]:v;}
}
