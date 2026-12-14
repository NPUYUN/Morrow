package com.mall4j.cloud.user.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.service.ConsumerSettingsService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/a/notification-preferences")
public class ConsumerNotificationPreferencesController {
    private final ConsumerSettingsService settings;

    public ConsumerNotificationPreferencesController(ConsumerSettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public ServerResponseEntity<ConsumerSettingsService.Preferences> get() {
        return ServerResponseEntity.success(settings.preferences());
    }

    @PutMapping
    public ServerResponseEntity<ConsumerSettingsService.Preferences> save(@RequestBody JsonNode input) {
        return ServerResponseEntity.success(settings.savePreferences(input));
    }
}
