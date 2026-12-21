package com.example.senioron.global.apiPayload.response;


import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.node.NullNode;
import com.example.senioron.global.apiPayload.code.BaseCode;
import com.example.senioron.global.apiPayload.code.ResultCode;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"status", "code", "message", "data"})
public class Response<T> {

    private final HttpStatus status;
    private final String code;
    private final String message;

    @Getter(onMethod_ = @JsonIgnore)
    private final T data;

    @Getter(onMethod_ = @JsonIgnore)
    private final boolean includeNullData;

    public Response(HttpStatus status, String code, String message, T data) {
        this(status, code, message, data, false);
    }

    private Response(HttpStatus status, String code, String message, T data, boolean includeNullData) {
        this.status = status;
        this.code = code;
        this.message = message;
        this.data = data;
        this.includeNullData = includeNullData;
    }

    public Response(boolean success, String code, String message) {
        this(success ? HttpStatus.OK : HttpStatus.UNAUTHORIZED, code, message, null);
    }

    public static Response<Void> ok() {
        return new Response<>(ResultCode.OK.getStatus(), ResultCode.OK.getCode(), ResultCode.OK.getMessage(), null);
    }

    public static <T> Response<T> ok(T data) {
        return new Response<>(ResultCode.OK.getStatus(), ResultCode.OK.getCode(), ResultCode.OK.getMessage(), data);
    }

    public static <T> Response<T> ok(ResultCode resultCode, T data) {
        return new Response<>(resultCode.getStatus(), resultCode.getCode(), resultCode.getMessage(), data);
    }

    /** data를 명시적으로 null로 포함해야 하는 정상 처리 응답에 사용한다. */
    public static <T> Response<T> okNoData(String message) {
        return new Response<>(ResultCode.OK.getStatus(), ResultCode.OK.getCode(), message, null, true);
    }

    public static <T> Response<T> of(BaseCode code, T data){
        return new Response<>(code.getStatus(), code.getCode(), code.getMessage(), data);
    }

    public static <T> Response<T> fail(BaseCode code) {
        return new Response<>(code.getStatus(), code.getCode(), code.getMessage(), null);
    }

    public static <T> Response<T> fail(BaseCode code, T data) {
        return new Response<>(code.getStatus(), code.getCode(), code.getMessage(), data);
    }

    @JsonGetter("data")
    public Object getDataForResponse() {
        return data == null && includeNullData ? NullNode.getInstance() : data;
    }

}
