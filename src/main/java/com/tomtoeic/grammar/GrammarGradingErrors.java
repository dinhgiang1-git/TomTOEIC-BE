package com.tomtoeic.grammar;

import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@Order(0)
@RestControllerAdvice(assignableTypes=GrammarGradingController.class)
public class GrammarGradingErrors {
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class})
    public ProblemDetail invalid(Exception e) {return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Nhập bản dịch từ 1 đến 2000 ký tự và ngôn ngữ đích vi hoặc en.");}
}
