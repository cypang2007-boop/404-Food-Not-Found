package com.foodnotfound.model;
public class GroupMessage {
 private String messageId, groupId, senderId, text, sentAt;
 public String getMessageId(){return messageId;} public void setMessageId(String v){messageId=v;}
 public String getGroupId(){return groupId;} public void setGroupId(String v){groupId=v;}
 public String getSenderId(){return senderId;} public void setSenderId(String v){senderId=v;}
 public String getText(){return text;} public void setText(String v){text=v;}
 public String getSentAt(){return sentAt;} public void setSentAt(String v){sentAt=v;}
}
