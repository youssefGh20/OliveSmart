package com.olivesmart.auth.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local development callback endpoint allowing manual Authorization Code + PKCE testing
 * without requiring an external browser redirect handler.
 */
@RestController
public class DevCallbackController {

    @GetMapping("/dev/callback")
    public Map<String, Object> callback(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String error
    ) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("received", code != null);
        if (code != null) {
            result.put("code", code);
        }
        if (state != null) {
            result.put("state", state);
        }
        if (error != null) {
            result.put("error", error);
        }
        return result;
    }
}
