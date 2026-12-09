package com.tomtoeic.vocabulary;

import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@Order(0)
@RestControllerAdvice(assignableTypes={VocabularyController.class,VocabularyCheckController.class,VocabularyReviewController.class})
public class VocabularyErrors {
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class})
    public ProblemDetail invalid(Exception ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Dữ liệu từ vựng không hợp lệ. Kiểm tra các trường bắt buộc và độ dài.");
    }
}
