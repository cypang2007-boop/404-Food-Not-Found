package com.foodnotfound.model;
/** Body of POST /messages. allowPersonalInfo=true after the user confirmed the #15 warning. */
public class MessageBody {
 private String userId, text;
 private Boolean allowPersonalInfo;
 public String getUserId(){return userId;} public void setUserId(String v){userId=v;}
 public String getText(){return text;} public void setText(String v){text=v;}
 public Boolean getAllowPersonalInfo(){return allowPersonalInfo;} public void setAllowPersonalInfo(Boolean v){allowPersonalInfo=v;}
}
