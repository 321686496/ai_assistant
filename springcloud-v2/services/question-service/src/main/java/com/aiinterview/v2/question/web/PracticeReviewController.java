package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.service.ReviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 复盘统计端点（requireUserId）：错题本 + 各 category 正确率 + source 溯源 + 薄弱标签。 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class PracticeReviewController {

    private final ReviewService reviewService;

    public PracticeReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @GetMapping("/practice/review")
    public ApiResponse<ReviewView> review(@RequestParam(required = false) String source,
                                          @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(reviewService.review(UserContext.requireUserId(), source, limit));
    }
}
