package com.foodnotfound.service;
import com.foodnotfound.model.CarpoolRequest;
import org.springframework.stereotype.Service;
@Service
public class CarpoolManager {
 private final CarpoolRequest[] requests = new CarpoolRequest[500];
 private int requestCount = 0;
 public CarpoolRequest create(CarpoolRequest r) {
  if(r.getDestinationArea()==null || r.getDestinationArea().isBlank()) throw new IllegalArgumentException("Destination required");
  if(r.getPreferredGroupSize()<2) throw new IllegalArgumentException("Group size must be at least 2");
  if(requestCount>=requests.length) throw new IllegalStateException("Request storage full");
  requests[requestCount++]=r; return r;
 }
 public CarpoolRequest[] getOpenRequests() {
  CarpoolRequest[] temp=new CarpoolRequest[requestCount]; int n=0;
  for(int i=0;i<requestCount;i++) if(requests[i]!=null && "OPEN".equals(requests[i].getStatus())) temp[n++]=requests[i];
  CarpoolRequest[] out=new CarpoolRequest[n]; for(int i=0;i<n;i++) out[i]=temp[i]; return out;
 }
 // TODO Member 4: destination/time matching, group capacity, join/leave, group closure,
 // temporary chat and AI request interpretation.
}
