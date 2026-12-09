package com.tomtoeic.assessment;

import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@Order(0)
@RestControllerAdvice(assignableTypes={AssessmentController.class,AdminDiagnosticController.class,com.tomtoeic.exam.ExamController.class,com.tomtoeic.exam.AdminExamController.class,com.tomtoeic.writing.WritingController.class,com.tomtoeic.writing.AdminWritingController.class})
public class AssessmentErrors {
    @ExceptionHandler(HttpMessageNotReadableException.class) public ProblemDetail malformed(Exception error) {return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,"JSON bài kiểm tra không hợp lệ.");}
    @ExceptionHandler(DataIntegrityViolationException.class) public ProblemDetail conflict(Exception error) {return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,"Nội dung đã thay đổi hoặc sourceKey bị trùng. Tải lại trước khi lưu.");}
}
