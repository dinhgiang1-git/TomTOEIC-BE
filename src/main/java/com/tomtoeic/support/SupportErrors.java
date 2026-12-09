package com.tomtoeic.support;

import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@Order(0)
@RestControllerAdvice(assignableTypes=SupportController.class)
public class SupportErrors {
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class})
    public ProblemDetail invalid(Exception error) {return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Tin nhắn không hợp lệ: nội dung tối đa2000 ký tự, ảnh tối đa1MiB, requestId là UUID.");}
}
