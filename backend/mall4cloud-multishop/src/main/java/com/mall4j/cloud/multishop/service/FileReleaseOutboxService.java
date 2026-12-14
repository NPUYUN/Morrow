package com.mall4j.cloud.multishop.service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
@Service
@org.springframework.scheduling.annotation.EnableScheduling
public class FileReleaseOutboxService {
 private final JdbcTemplate jdbc;private final ObjectMapper json;private final FileReferenceFeignClient files;
 public FileReleaseOutboxService(JdbcTemplate jdbc,ObjectMapper json,FileReferenceFeignClient files){this.jdbc=jdbc;this.json=json;this.files=files;}
 @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
 public void enqueueAfterRollback(FileReferenceRequest request){enqueue(request);}
 public void enqueue(FileReferenceRequest request){try{jdbc.update("INSERT INTO morrow_file_release_outbox(request_json) VALUES(?)",json.writeValueAsString(request));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Cannot persist file release",e);}}
 @Scheduled(fixedDelayString="${morrow.files.release-delay-ms:30000}")
 public void retry(){
  for(var row:jdbc.queryForList("SELECT release_id,request_json FROM morrow_file_release_outbox WHERE completed_at IS NULL AND next_attempt_at<=UTC_TIMESTAMP(3) ORDER BY release_id LIMIT 20")){
   Object id=row.get("release_id");
   // A short lease prevents multiple workers from repeatedly dispatching the same row.
   if(jdbc.update("UPDATE morrow_file_release_outbox SET attempts=attempts+1,next_attempt_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 2 MINUTE) WHERE release_id=? AND completed_at IS NULL AND next_attempt_at<=UTC_TIMESTAMP(3)",id)!=1)continue;
   try{var response=files.release(json.readValue(row.get("request_json").toString(),FileReferenceRequest.class));if(response!=null&&response.isSuccess())jdbc.update("UPDATE morrow_file_release_outbox SET completed_at=UTC_TIMESTAMP(3) WHERE release_id=?",id);}catch(Exception ignored){ /* retry the same idempotent reference release */ }
  }
 }
}
