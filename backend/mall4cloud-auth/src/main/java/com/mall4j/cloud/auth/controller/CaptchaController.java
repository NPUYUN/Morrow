package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.auth.dto.CaptchaChallenge;
import com.mall4j.cloud.auth.dto.CaptchaChallengeRequest;
import com.mall4j.cloud.auth.dto.CaptchaCheckRequest;
import com.mall4j.cloud.auth.dto.CaptchaProof;
import com.mall4j.cloud.auth.service.CaptchaChallengeService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author FrozenWatermelon
 * @date 2020/7/30
 */
@RestController
@RequestMapping("/ua/captcha")
@Tag(name = "验证码")
public class CaptchaController {

	private final CaptchaChallengeService captchaChallengeService;

	public CaptchaController(CaptchaChallengeService captchaChallengeService) {
		this.captchaChallengeService = captchaChallengeService;
	}

	@PostMapping({ "/get" })
	public ServerResponseEntity<CaptchaChallenge> get(@RequestBody CaptchaChallengeRequest request) {
		return ServerResponseEntity.success(captchaChallengeService.create(request));
	}

	@PostMapping({ "/check" })
	public ServerResponseEntity<CaptchaProof> check(@RequestBody CaptchaCheckRequest request) {
		return ServerResponseEntity.success(captchaChallengeService.check(request));
	}

	@GetMapping(value = "/image/{captchaToken}/{kind}")
	public ResponseEntity<byte[]> image(@PathVariable String captchaToken, @PathVariable String kind) {
		CaptchaChallengeService.ImageResource image = captchaChallengeService.image(captchaToken, kind);
		return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType()))
				.cacheControl(CacheControl.noStore()).body(image.bytes());
	}

}
