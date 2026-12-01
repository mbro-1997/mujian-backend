package com.mujian.backend.prop.service;

import com.mujian.backend.common.api.ApiResponse;
import com.mujian.backend.infrastructure.storage.PrivateMaterialStore;
import com.mujian.backend.infrastructure.storage.PropDisplayImage;
import com.mujian.backend.prop.vo.PublicImageViewVO;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.core.MethodParameter;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** 业务选出已发布版本后生成地址，数据库事务结束后再补齐 COS 展示副本。 */
@ControllerAdvice
public class PublicPropImages implements ResponseBodyAdvice<Object> {
  private static final String PENDING = PublicPropImages.class.getName();
  private final PrivateMaterialStore privateMaterialStore;
  private final String baseUrl;

  public PublicPropImages(PrivateMaterialStore privateMaterialStore, Environment environment) {
    this.privateMaterialStore = privateMaterialStore;
    String publicHost = environment.getProperty("mj.cos.public-base-url", "").strip();
    if (publicHost.isEmpty()) {
      publicHost = "https://" + environment.getRequiredProperty("mj.cos.bucket") + ".cos."
          + environment.getRequiredProperty("mj.cos.region") + ".myqcloud.com";
    }
    URI root = URI.create(publicHost);
    if (!"https".equals(root.getScheme()) || root.getHost() == null || root.getQuery() != null
        || root.getUserInfo() != null || root.getFragment() != null) {
      throw new IllegalArgumentException("mj.cos.public-base-url 必须使用 HTTPS 公开资源前缀");
    }
    baseUrl = (publicHost.endsWith("/") ? publicHost : publicHost + "/")
        + (environment.matchesProfiles("test") ? "mobile-test/" : "");
  }

  /** 同一次响应按源文件去重，历史快照直接使用冻结的键。 */
  @SuppressWarnings("unchecked")
  public PublicImageViewVO describe(String key) {
    String digest = PropDisplayImage.digest(key);
    RequestAttributes request = RequestContextHolder.getRequestAttributes();
    if (request != null) {
      Set<String> keys = (Set<String>) request.getAttribute(PENDING, RequestAttributes.SCOPE_REQUEST);
      if (keys == null) {
        keys = new LinkedHashSet<>();
        request.setAttribute(PENDING, keys, RequestAttributes.SCOPE_REQUEST);
      }
      keys.add(key);
    }
    String prefix = baseUrl + PropDisplayImage.directory(digest);
    return new PublicImageViewVO(prefix + "large.jpg", prefix + "thumb.jpg", digest);
  }

  @Override
  public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
    return true;
  }

  /** 先确认业务鉴权及事务成功；首次响应发出前确保大小图均已写入。 */
  @Override
  @SuppressWarnings("unchecked")
  public Object beforeBodyWrite(Object body, MethodParameter method, MediaType type,
      Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest httpRequest,
      ServerHttpResponse response) {
    RequestAttributes request = RequestContextHolder.getRequestAttributes();
    if (request == null) return body;
    Set<String> keys = (Set<String>) request.getAttribute(PENDING, RequestAttributes.SCOPE_REQUEST);
    if (keys == null) return body;
    request.removeAttribute(PENDING, RequestAttributes.SCOPE_REQUEST);
    boolean success = body instanceof ApiResponse<?> result && "OK".equals(result.code())
        || body instanceof Map<?, ?> resultMap && "OK".equals(resultMap.get("code"));
    if (success) for (String key : keys) privateMaterialStore.publishPropDisplay(key);
    return body;
  }
}
