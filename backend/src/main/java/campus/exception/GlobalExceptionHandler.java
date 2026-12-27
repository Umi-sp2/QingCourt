package campus.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<?> business(BusinessException failure) {
        return error(400, failure.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> malformedBody() {
        return error(400, "参数格式错误");
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<?> stale(ConflictException failure) {
        return error(409, failure.getMessage());
    }

    @ExceptionHandler({DuplicateKeyException.class, ConcurrencyFailureException.class})
    ResponseEntity<?> conflict() {
        return error(409, "记录冲突或数据库繁忙，请刷新后重试");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException failure) {
        return error(failure.getStatusCode().value(), failure.getReason());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception failure) {
        if (failure instanceof ErrorResponse webError && webError.getStatusCode().is4xxClientError()) {
            return error(webError.getStatusCode().value(), "请求不符合接口要求");
        }
        // 保留完整堆栈供后端定位，禁止把内部异常信息回传给调用方。
        log.error("未处理的服务异常", failure);
        return error(500, "服务暂时不可用，请稍后重试");
    }

    private ResponseEntity<?> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message == null ? "请求失败" : message));
    }
}
