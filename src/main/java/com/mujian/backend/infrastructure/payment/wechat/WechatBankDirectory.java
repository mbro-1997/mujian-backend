package com.mujian.backend.infrastructure.payment.wechat;

import static com.mujian.backend.common.support.D2Values.unavailable;

import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.TradingReason;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.net.http.HttpRequest;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 微信银行组件；只在有效签名的完整分页回执到齐后缓存目录。 */
@Component
@org.springframework.context.annotation.Profile("!test")
public class WechatBankDirectory implements BankDirectory {
  private static final String ROOT = "/v3/capital/capitallhh/";

  private record Cached(Instant expires, List<JsonNode> rows) {}

  private final Map<String, Cached> snapshots = new LinkedHashMap<>(32, 0.75f, true);
  private final WechatPaymentGateway wechatPaymentGateway;
  private final Clock clock;

  public WechatBankDirectory(WechatPaymentGateway wechatPaymentGateway, Clock clock) {
    this.wechatPaymentGateway = wechatPaymentGateway;
    this.clock = clock;
  }

  /** 对公银行在进入填表页时查询；开户名称和检索别名分别保留。 */
  public List<Bank> banks() {
    return rows("banks/corporate-banking", true).stream()
        .map(
            row -> {
              if (!row.path("need_bank_branch").isBoolean())
                throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
              return new Bank(
                  text(row, "bank_alias_code"),
                  text(row, "bank_alias"),
                  text(row, "account_bank"),
                  row.get("need_bank_branch").asBoolean());
            })
        .toList();
  }

  /** 仅在所选银行需要支行时使用省市目录。 */
  public List<Option> provinces() {
    return areas("areas/provinces", "province");
  }

  /** 根据微信省份编码读取城市。 */
  public List<Option> cities(String province) {
    return areas("areas/provinces/" + digits(province) + "/cities", "city");
  }

  /** 以银行别名编码及城市筛选支行，核对回包银行身份。 */
  public List<Option> branches(String bank, String city) {
    return rows("banks/" + digits(bank) + "/branches?city_code=" + digits(city), true).stream()
        .map(row -> new Option(text(row, "bank_branch_id"), text(row, "bank_branch_name")))
        .toList();
  }

  /** 微信地区编码为整数，业务端作为标识字符串使用。 */
  private List<Option> areas(String path, String type) {
    return rows(path, false).stream()
        .map(
            row -> {
              if (!row.path(type + "_code").isIntegralNumber())
                throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
              return new Option(row.get(type + "_code").asString(), text(row, type + "_name"));
            })
        .toList();
  }

  /** 查询分页快照，单次回包有界；失败不缓存部分结果。 */
  private List<JsonNode> rows(String path, boolean paged) {
    synchronized (snapshots) {
      Cached cached = snapshots.get(path);
      if (cached != null && cached.expires().isAfter(clock.instant())) return cached.rows();
    }
    List<JsonNode> result = new ArrayList<>();
    int count, total;
    do {
      String query =
          paged ? (path.contains("?") ? "&" : "?") + "offset=" + result.size() + "&limit=100" : "";
      WechatPaymentGateway.Reply reply =
          wechatPaymentGateway.signedExchange(
              wechatPaymentGateway.merchantId(),
              "GET",
              ROOT + path + query,
              "",
              "application/json",
              HttpRequest.BodyPublishers.noBody(),
              null);
      JsonNode body = reply.body(), data = body.path("data");
      if (reply.status() == 404
          && "NOT_FOUND".equals(body.path("code").asString())
          && result.isEmpty()) return List.of();
      if (reply.status() != 200
          || !body.path("total_count").canConvertToInt()
          || !body.path("total_count").isIntegralNumber())
        throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
      total = body.get("total_count").asInt();
      count = data.isArray() ? data.size() : 0;
      if (total < 0
          || (total > 0 && count == 0)
          || result.size() + count > total
          || paged
              && (body.path("offset").asInt(-1) != result.size()
                  || body.path("count").asInt(-1) != count)
          || !paged && count != total)
        throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
      if (path.contains("/branches?")
          && !path.startsWith("banks/" + text(body, "bank_alias_code") + "/"))
        throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
      data.forEach(result::add);
    } while (result.size() < total);
    List<JsonNode> complete = List.copyOf(result);
    synchronized (snapshots) {
      snapshots.put(path, new Cached(clock.instant().plus(Duration.ofHours(1)), complete));
      if (snapshots.size() > 128) snapshots.remove(snapshots.keySet().iterator().next());
    }
    return complete;
  }

  /** 限制标识为数字路径段。 */
  private static String digits(String code) {
    if (code == null || !code.matches("[0-9]{1,32}")) throw ApiFailure.invalid();
    return code;
  }

  /** 必填文本缺失时保留渠道异常，不能生成猜测值。 */
  static String text(JsonNode node, String key) {
    if (!node.path(key).isString() || node.path(key).asString().isBlank())
      throw unavailable(TradingReason.PAYMENT_CHANNEL_UNAVAILABLE.name());
    return node.get(key).asString();
  }
}
