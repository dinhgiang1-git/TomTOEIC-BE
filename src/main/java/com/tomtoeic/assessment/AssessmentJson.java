package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AssessmentJson {
    public final ObjectMapper mapper;
    public AssessmentJson(ObjectMapper mapper) {this.mapper=mapper;}
    public ObjectNode object() {return mapper.createObjectNode();}
    public ArrayNode array() {return mapper.createArrayNode();}
    public JsonNode parse(String text) {try {return mapper.readTree(text);}catch(Exception e) {throw new IllegalStateException("Invalid stored assessment JSON",e);}}
    public String hash(JsonNode value) {try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(value).toString().getBytes(StandardCharsets.UTF_8)));}catch(Exception e) {throw new IllegalStateException(e);}}
    private JsonNode canonical(JsonNode value) {
        if(value.isObject()) {var out=object();List<String> keys=new ArrayList<>();value.fieldNames().forEachRemaining(keys::add);Collections.sort(keys);for(String key:keys) out.set(key,canonical(value.get(key)));return out;}
        if(value.isArray()) {var out=array();for(var item:value) out.add(canonical(item));return out;}return value;
    }
    public static String id() {return UlidCreator.getMonotonicUlid().toString();}
    public static ResponseStatusException bad(String message) {return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    public static ResponseStatusException missing() {return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy nội dung hoặc lượt làm bài của bạn.");}
    public static ResponseStatusException conflict(String message) {return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    public static void require(boolean valid,String message) {if(!valid) throw bad(message);}
    public static int integer(JsonNode n,String key,int min,int max) {
        var value=n.path(key);require(value.isIntegralNumber() && value.canConvertToInt(),key+" phải là số nguyên.");int number=value.asInt();require(number>=min && number<=max,key+" vượt giới hạn.");return number;
    }
    public static long revision(JsonNode n,String key) {var value=n.path(key);require(value.isIntegralNumber() && value.canConvertToLong() && value.asLong()>=0,key+" phải là số nguyên không âm.");return value.asLong();}
    public static String text(JsonNode n,String key,int max,boolean required) {var value=n.get(key);if(value==null || value.isNull()) {if(required) throw bad("Thiếu "+key);return null;}require(value.isTextual(),key+" phải là chuỗi.");String result=value.asText().strip();require(result.length()<=max && (!required || !result.isBlank()),key+" không hợp lệ.");return result;}
    public static boolean bool(JsonNode n,String key) {require(n.path(key).isBoolean(),key+" phải là boolean.");return n.path(key).asBoolean();}
    public static String requestId(JsonNode n) {String value=text(n,"requestId",36,true);require(value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"),"requestId phải là UUID.");return UUID.fromString(value).toString();}
    public static void url(String value) {if(value==null || value.isBlank()) return;try {var u=URI.create(value);require("https".equals(u.getScheme()) && u.getHost()!=null && u.getUserInfo()==null,"URL phải là HTTPS không chứa credential.");}catch(IllegalArgumentException e) {throw bad("URL không hợp lệ.");}}
}
