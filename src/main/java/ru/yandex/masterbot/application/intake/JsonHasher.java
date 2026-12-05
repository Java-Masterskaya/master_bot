package ru.yandex.masterbot.application.intake;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

@Component
public class JsonHasher {
  private final ObjectMapper objectMapper;

  public JsonHasher(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public String sha256Hex(JsonNode node) {
    String canonical = canonicalize(node);
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return toHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  private String canonicalize(JsonNode node) {
    try {
      return objectMapper.writeValueAsString(sort(node));
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Failed to canonicalize JSON", e);
    }
  }

  private JsonNode sort(JsonNode node) {
    if (node == null || node.isValueNode()) {
      return node;
    }
    if (node.isArray()) {
      ArrayNode result = objectMapper.createArrayNode();
      node.forEach(item -> result.add(sort(item)));
      return result;
    }

    Map<String, JsonNode> sorted = new TreeMap<>();
    Iterator<Map.Entry<String, JsonNode>> it = node.fields();
    while (it.hasNext()) {
      Map.Entry<String, JsonNode> e = it.next();
      sorted.put(e.getKey(), sort(e.getValue()));
    }
    ObjectNode result = objectMapper.createObjectNode();
    sorted.forEach(result::set);
    return result;
  }

  private static String toHex(byte[] bytes) {
    StringBuilder sb = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) {
      sb.append(Character.forDigit((b >> 4) & 0xF, 16));
      sb.append(Character.forDigit(b & 0xF, 16));
    }
    return sb.toString();
  }
}
