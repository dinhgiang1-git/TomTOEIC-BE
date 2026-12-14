package com.tomtoeic.listening;

import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;

@Order(0)
@RestControllerAdvice(assignableTypes={ListeningController.class,VideoController.class,ListeningStudioController.class})
public class ListeningErrors {
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class})
    public ProblemDetail invalid(Exception e) {return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"Thông tin bài nghe không hợp lệ. Kiểm tra version, UUID, chế độ và độ dài câu trả lời.");}
}
