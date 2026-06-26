package com.tsmc.pmc.common;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice(basePackages = "com.tsmc.pmc.controller")
public class ApiResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType,
                            Class<? extends HttpMessageConverter<?>> converterType) {
        // already an envelope or springdoc/actuator output? leave it alone
        Class<?> declaring = returnType.getContainingClass();
        if (declaring == null) return false;
        if (ApiResponse.class.isAssignableFrom(returnType.getParameterType())) return false;
        if (declaring.getName().contains("springdoc")) return false;
        if (declaring.getName().contains("actuate")) return false;
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body,
                                  MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body instanceof ApiResponse<?>) return body;
        return ApiResponse.ok(body);
    }
}