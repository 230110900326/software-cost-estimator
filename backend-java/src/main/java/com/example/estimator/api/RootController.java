package com.example.estimator.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import java.net.URI;

/** Handles root requests that bypass a literal single-slash Worker route when query parameters are present. */
@Controller
public class RootController {
    private static final URI WORKSPACE = URI.create("https://wangdada.site/v/assessment-workspace-20261216");

    @GetMapping({"/", "/index.html"})
    public ResponseEntity<String> root(HttpServletRequest request) {
        String host = request.getHeader("Host");
        if (host != null && (host.equals("wangdada.site") || host.startsWith("wangdada.site:"))) {
            return ResponseEntity.status(HttpStatus.FOUND).location(WORKSPACE).build();
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, "text/html; charset=utf-8")
                .body("<!doctype html><html lang=\"zh-CN\"><meta charset=\"UTF-8\"><title>软件造价评估服务</title><body style=\"font-family:Segoe UI,Microsoft YaHei;padding:32px\"><h2>软件造价评估 API 服务运行中</h2><p>前端请访问 <a href=\"http://127.0.0.1:5173\">http://127.0.0.1:5173</a>，健康检查：<a href=\"/api/v1/health\">/api/v1/health</a></p></body></html>");
    }
}
