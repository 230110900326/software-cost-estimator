package com.example.estimator.api;

import com.example.estimator.project.ProjectService;
import com.example.estimator.settings.AppSettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {
    private final AppSettingsService settings;
    private final ProjectService projects;

    public SettingsController(AppSettingsService settings, ProjectService projects) {
        this.settings = settings;
        this.projects = projects;
    }

    @GetMapping
    public Map<String, Object> settings() {
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("pricing", settings.pricingResponse());
        output.put("standard", settings.standardInfo());
        output.put("runtime", projects.systemInfo());
        return output;
    }

    @GetMapping("/templates")
    public Map<String, Object> templates() {
        return settings.templates();
    }

    @PostMapping("/templates")
    public Map<String, Object> createTemplate(@RequestBody Map<String, Object> request) {
        return settings.createTemplate(request);
    }

    @DeleteMapping("/templates/{templateId}")
    public void deleteTemplate(@PathVariable String templateId) {
        settings.deleteTemplate(templateId);
    }

    @PutMapping("/templates/{templateId}")
    public Map<String, Object> saveTemplate(@PathVariable String templateId, @RequestBody Map<String, Object> request) {
        return settings.updateTemplateParameters(templateId, request);
    }

    @PostMapping("/templates/{templateId}/reset")
    public Map<String, Object> resetTemplate(@PathVariable String templateId) {
        return settings.resetTemplateParameters(templateId);
    }

    @PutMapping("/pricing")
    public Map<String, Object> updatePricing(@RequestBody Map<String, Object> request) {
        return settings.updatePricingConfig(request);
    }

    @PostMapping("/pricing/reset")
    public Map<String, Object> resetPricing() {
        return settings.resetPricingConfig();
    }

    @PutMapping("/general")
    public Map<String, Object> updateGeneral(@RequestBody Map<String, Object> request) {
        return settings.updateGeneralConfig(request);
    }

    @PostMapping("/general/reset")
    public Map<String, Object> resetGeneral() {
        return settings.resetGeneralConfig();
    }
}
