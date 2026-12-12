package com.mall4j.cloud.product.controller.app;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.*;
import com.mall4j.cloud.product.vo.consumer.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@RestController
public class ReviewInteractionController {
    private final ReviewInteractionService service;private final ConsumerReviewService reviews;
    public ReviewInteractionController(ReviewInteractionService service,ConsumerReviewService reviews){this.service=service;this.reviews=reviews;}
    @PutMapping("/a/reviews/{reviewId}/like") public ServerResponseEntity<ReviewPublicVO> like(@PathVariable String reviewId,@RequestBody JsonNode input){return ServerResponseEntity.success(service.like(id(reviewId),input));}
    @PostMapping("/a/reviews/{reviewId}/reports") public ServerResponseEntity<Map<String,Object>> report(@PathVariable String reviewId,@RequestBody JsonNode input,@RequestHeader(value="Idempotency-Key",required=false) String key){return ServerResponseEntity.success(service.report(id(reviewId),input,key));}
    @PutMapping("/a/reviews/{reviewId}") public ServerResponseEntity<ReviewMineVO> edit(@PathVariable String reviewId,@RequestBody JsonNode input){return ServerResponseEntity.success(reviews.edit(reviewId,input));}
    @GetMapping("/p/review-reports/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String status,@RequestParam(required=false) String reviewId){return ServerResponseEntity.success(service.page(pageNum,pageSize,status,reviewId));}
    @PostMapping("/p/review-reports/{reportId}/resolve") public ServerResponseEntity<Map<String,Object>> resolve(@PathVariable String reportId,@RequestBody JsonNode input){return ServerResponseEntity.success(service.resolve(id(reportId),input));}
}
