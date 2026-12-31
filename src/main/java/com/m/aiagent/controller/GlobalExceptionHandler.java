package com.m.aiagent.controller;

import com.m.aiagent.service.EnterpriseKnowledgeException;
import com.m.aiagent.service.ReceiptExtractException;
import com.m.aiagent.service.ReceiptVerifyException;
import com.m.aiagent.service.WaybillMatchException;
import com.m.aiagent.service.WikiCompileException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(WaybillMatchException.class)
    public ResponseEntity<Map<String, String>> handleMatchFailure(WaybillMatchException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(ReceiptVerifyException.class)
    public ResponseEntity<Map<String, String>> handleVerifyFailure(ReceiptVerifyException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(ReceiptExtractException.class)
    public ResponseEntity<Map<String, String>> handleExtractFailure(ReceiptExtractException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(WikiCompileException.class)
    public ResponseEntity<Map<String, String>> handleCompileFailure(WikiCompileException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(EnterpriseKnowledgeException.class)
    public ResponseEntity<Map<String, String>> handleEnterpriseKnowledgeFailure(EnterpriseKnowledgeException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(Map.of("error", message));
    }
}