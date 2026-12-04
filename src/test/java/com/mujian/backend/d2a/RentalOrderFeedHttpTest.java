package com.mujian.backend.d2a;

import static com.mujian.backend.common.support.D2Values.now;
import static com.mujian.backend.common.support.D2Values.view;
import static org.junit.jupiter.api.Assertions.*;

import com.mujian.backend.infrastructure.payment.wechat.PaymentGateway.PaymentFact;
import com.mujian.backend.infrastructure.payment.wechat.PaymentGateway.SuborderFact;
import com.mujian.backend.order.service.OrderFormation;
import com.mujian.backend.payment.domain.ChannelSuborderDO;
import com.mujian.backend.payment.domain.PaymentOrderDO;
import com.mujian.backend.payment.mapper.PaymentOrderMapper;
import com.mujian.backend.payment.service.PaymentWorkTransaction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 隔离数据库与真实 HTTP；用分厂付款、履约及双方评价业务入口产生分类事实。 */
class RentalOrderFeedHttpTest {
  private static final String FEED = "/api/me/rental-order-feed";
  private static final List<String> TABS = List.of("pending_payment", "pending_acceptance",
      "pending_receipt", "renting", "returning", "pending_review", "completed", "closed");

  /** 复用正式报价输入新建单厂清单，使同一买家同时拥有未成单批次及正式订单。 */
  private String nextCheckout(D3BQuoteTest fixture) throws Exception {
    String day = now(fixture.f.clock).toLocalDate().plusDays(5).toString();
    String list = fixture.call("POST", "/api/me/checklists", view("sourceType", "manual",
        "startDate", day, "endDate", day), fixture.buyer, fixture.key(), 200).path("resourceId").asString();
    fixture.call("POST", "/api/me/checklists/" + list + "/items", view("expectedVersion", 0,
        "skuId", fixture.sku, "quantity", 1, "remark", null), fixture.buyer, fixture.key(), 200);
    Map<String,Object> input = new HashMap<>(fixture.input);
    input.put("checklistId", list);
    input.put("expectedVersion", 1);
    input.put("deliveries", List.of(view("factoryId", fixture.factoryId, "outboundService", "self_pickup",
        "returnService", "user_return", "buyerRemark", null)));
    return fixture.submitQuoted(fixture.buyer, input);
  }

  /** 查询列表与角标，每个成功响应同时按运行中的机器契约校验。 */
  private JsonNode get(D3BQuoteTest fixture, String path) throws Exception {
    return fixture.call("GET", path, null, fixture.buyer, null, 200);
  }

  /** 分类角标逐一与相同过滤条件的列表总数核对，再比较各分类并集与全部。 */
  private void assertPartition(D3BQuoteTest fixture, Map<String,Integer> expected) throws Exception {
    JsonNode counts = get(fixture, FEED + "/counts");
    Set<String> ids = new HashSet<>();
    for (String tab : TABS) {
      JsonNode page = get(fixture, FEED + "?view=" + tab);
      int count = expected.getOrDefault(tab, 0);
      assertEquals(count, counts.path(tab).asInt(-1), tab);
      assertEquals(Integer.toString(count), page.path("total").asString(), tab);
      for (JsonNode row : page.path("items")) {
        assertEquals(tab, row.path("stage").asString());
        assertTrue(ids.add(row.path("id").asString()), "分类交集 " + row);
      }
    }
    JsonNode all = get(fixture, FEED);
    int processing = 0;
    for (JsonNode row : all.path("items")) {
      if ("processing".equals(row.path("stage").asString())) {
        processing++;
        assertTrue(ids.add(row.path("id").asString()));
      } else assertTrue(ids.contains(row.path("id").asString()));
    }
    assertEquals(expected.getOrDefault("processing", 0).intValue(), processing);
    assertEquals(processing, counts.path("processing").asInt(-1));
    assertEquals(ids.size(), counts.path("all").asInt(-1));
    assertEquals(Integer.toString(ids.size()), all.path("total").asString());
    assertEquals(ids.size(), all.path("items").size());
  }

  /** 从当前买家列表中核对支付、部分实收、拆单、混排及同一创建时间的翻页顺序。 */
  @Test
  void splitBatchAndPendingPaymentAreExclusiveWithStablePages() throws Exception {
    D3BQuoteTest fixture = new D3BQuoteTest();
    try {
      fixture.start();
      fixture.secondFactory();
      String batch = fixture.submitQuoted(fixture.buyer, fixture.input);
      JsonNode payable = get(fixture, FEED + "?view=pending_payment").at("/items/0");
      assertEquals(batch, payable.path("id").asString());
      assertEquals("checkout_batch", payable.path("recordType").asString());
      assertTrue(payable.path("actions").toString().contains("\"pay\""));
      System.out.println("FEED_BATCH_SAMPLE " + payable);

      PaymentOrderMapper payments = fixture.f.app.getBean(PaymentOrderMapper.class);
      PaymentOrderDO payment = payments.selectPaymentByBatch(batch, false);
      List<ChannelSuborderDO> suborders = payments.selectSubordersByPayment(payment.id(), false);
      assertEquals(2, suborders.size());
      Instant beforeExpiry = fixture.f.clock.at;
      try {
        fixture.f.clock.at = payment.expireAt().atZone(com.mujian.backend.common.support.D2Values.ZONE).toInstant();
        assertEquals("0", get(fixture, FEED + "?view=pending_payment").path("total").asString());
        assertFalse(get(fixture, FEED).at("/items/0/actions").toString().contains("\"pay\""));
      } finally {
        fixture.f.clock.at = beforeExpiry;
      }
      PaymentWorkTransaction work = fixture.f.app.getBean(PaymentWorkTransaction.class);
      SuborderFact first = fixture.cash(suborders.get(0), "SUCCESS");
      work.observe(batch, new PaymentFact("test-app", "test-platform", payment.id(), List.of(first), false), false);
      JsonNode checking = get(fixture, FEED).at("/items/0");
      assertEquals("processing", checking.path("stage").asString());
      assertFalse(checking.path("actions").toString().contains("\"pay\""));
      assertPartition(fixture, Map.of("processing", 1));

      work.observe(batch, new PaymentFact("test-app", "test-platform", payment.id(),
          List.of(first, fixture.cash(suborders.get(1), "SUCCESS")), false), true);
      List<String> orders = fixture.f.app.getBean(OrderFormation.class).form(batch);
      assertEquals(2, orders.size());
      String next = nextCheckout(fixture);
      assertPartition(fixture, Map.of("pending_payment", 1, "pending_acceptance", 2));
      List<String> sortedOrders = new ArrayList<>(orders);
      sortedOrders.sort(Comparator.reverseOrder());
      List<String> mixed = List.of(sortedOrders.get(0), sortedOrders.get(1), next);
      assertEquals(1, fixture.f.db.queryForObject(
          "SELECT COUNT(DISTINCT created_at) FROM (SELECT created_at FROM rental_order WHERE checkout_batch_id=?"
              + " UNION ALL SELECT created_at FROM checkout_batch WHERE id=?) tied", Integer.class, batch, next));
      for (int index = 0; index < mixed.size(); index++) {
        JsonNode page = get(fixture, FEED + "?pageSize=1&page=" + (index + 1));
        assertEquals("3", page.path("total").asString());
        assertEquals(mixed.get(index), page.at("/items/0/id").asString());
        if (index < 2) {
          assertEquals(sortedOrders.get(index), get(fixture, FEED + "?view=pending_acceptance&pageSize=1&page="
              + (index + 1)).at("/items/0/id").asString());
        }
      }
      assertEquals(0, get(fixture, FEED + "?page=4&pageSize=1").path("items").size());
      String orderNo = fixture.f.db.queryForObject("SELECT order_no FROM rental_order WHERE id=?",
          String.class, orders.get(0));
      JsonNode match = get(fixture, FEED + "?keyword=" + orderNo);
      assertEquals("1", match.path("total").asString());
      assertEquals(orders.get(0), match.at("/items/0/id").asString());
      JsonNode matchedCounts = get(fixture, FEED + "/counts?keyword=" + orderNo);
      assertEquals(1, matchedCounts.path("all").asInt(-1));
      assertEquals(1, matchedCounts.path("pending_acceptance").asInt(-1));
      assertEquals(0, matchedCounts.path("pending_payment").asInt(-1));
      System.out.println("FEED_ORDER_SAMPLE " + match.at("/items/0"));

      D2ApplicationTest.User stranger = fixture.f.user();
      assertEquals("0", fixture.call("GET", FEED, null, stranger, null, 200).path("total").asString());
      assertEquals(0, fixture.call("GET", FEED + "/counts", null, stranger, null, 200).path("all").asInt(-1));
      fixture.call("GET", FEED, null, fixture.supplier, null, 403);
      fixture.call("GET", FEED + "?view=unknown", null, fixture.buyer, null, 400);
      String factoryOrder = fixture.f.db.queryForObject(
          "SELECT id FROM rental_order WHERE checkout_batch_id=? AND factory_id=?", String.class, batch, fixture.factoryId);
      fixture.call("POST", "/api/me/factory-orders/" + factoryOrder + "/accept", view("expectedVersion", 0),
          fixture.supplier, fixture.key(), 200);
      assertEquals("pending_outbound", get(fixture, FEED + "?view=pending_receipt").at("/items/0/stageDetail").asString());
    } finally {
      fixture.stop();
    }
  }

  /** 实际出库、收货、发起归还；已完成后与既有评价资格接口比对。 */
  @Test
  void fulfillmentAndBuyerReviewFollowExistingEligibility() throws Exception {
    D4RecoveryHttpTest delivery = new D4RecoveryHttpTest();
    D3BQuoteTest fixture = delivery.fixture();
    try {
      fixture.start();
      String order = delivery.dispatch(fixture);
      assertPartition(fixture, Map.of("pending_receipt",1));
      assertEquals("receipt_checking", get(fixture, FEED + "?view=pending_receipt").at("/items/0/stageDetail").asString());
      String path = "/api/me/rental-orders/" + order;
      fixture.call("POST", path + "/receipt/confirm", view("expectedVersion", 0), fixture.buyer,
          fixture.key(), 200);
      assertPartition(fixture, Map.of("renting", 1));
      Instant originalTime = fixture.f.clock.at;
      try {
        fixture.f.clock.at = originalTime.plus(java.time.Duration.ofDays(6));
        JsonNode overdue = get(fixture, FEED + "?view=renting").at("/items/0");
        assertEquals("overdue", overdue.path("stageDetail").asString());
        assertTrue(overdue.path("labels").toString().contains("\"overdue\""));
      } finally {
        fixture.f.clock.at = originalTime;
      }
      String sent = com.mujian.backend.common.support.D2Values.time(now(fixture.f.clock));
      fixture.call("POST", path + "/return-shipment/send", view("expectedVersion", 0, "handoverMethod",
          "self_delivery", "sentAt", sent, "trackingNo", null, "carrierName", null,
          "remark", "自行送回", "disputed", false), fixture.buyer, fixture.key(), 200);
      assertPartition(fixture, Map.of("returning",1));
      assertEquals("return_in_transit", get(fixture, FEED + "?view=returning").at("/items/0/stageDetail").asString());

      fixture.call("POST", "/api/admin/rental-orders/" + order + "/return-check/arrival",
          view("expectedVersion", 0, "reason", "现场确认已到厂"), null, fixture.key(), 200);
      assertEquals("return_checking", get(fixture, FEED + "?view=returning").at("/items/0/stageDetail").asString());
      String checkId = fixture.f.db.queryForObject("SELECT id FROM order_return_check WHERE rental_order_id=?",
          String.class, order);
      String claimId = fixture.key().replace("-", "");
      fixture.f.app.getBean(com.mujian.backend.dispute.mapper.ClaimMapper.class)
          .insertOrderClaimDraft(claimId, order, checkId, fixture.supplier.id(), fixture.key(), now(fixture.f.clock));
      try {
        fixture.f.db.update("""
            UPDATE order_claim SET claim_status='submitted', problem_summary='夹具', claimed_amount_fen=100,
              problem_type='damaged', affected_items_json=JSON_ARRAY() WHERE id=?
            """, claimId);
        assertFalse(get(fixture, FEED).at("/items/0/labels").toString().contains("\"claim\""));
        fixture.f.db.update("""
            UPDATE order_claim SET claim_status='waiting_user_response', approved_amount_fen=100,
              user_response_deadline_at=? WHERE id=?
            """, now(fixture.f.clock).plusDays(1), claimId);
        assertTrue(get(fixture, FEED).at("/items/0/labels").toString().contains("\"claim\""));
      } finally {
        fixture.f.db.update("DELETE FROM order_claim WHERE id=?", claimId);
      }

      fixture.f.db.update("UPDATE rental_order SET order_status='completed' WHERE id=?", order);
      String eligibility = "/api/me/review-orders/" + order + "/eligibility?businessType=rental_order";
      assertTrue(get(fixture, eligibility).path("canReview").asBoolean());
      assertPartition(fixture, Map.of("pending_review",1));
      assertTrue(get(fixture, FEED + "?view=pending_review").at("/items/0/actions").toString().contains("\"submit_review\""));
      String issueId = fixture.key().replace("-", "");
      fixture.f.db.update("""
          INSERT INTO order_issue_report
            (id, issue_no, submit_idempotency_key, rental_order_id, reporter_user_id, reporter_role, issue_scene,
             primary_issue_type, issue_summary, fulfillment_effect, issue_status, reported_at, version, created_at, updated_at)
          VALUES (?, ?, ?, ?, ?, 'buyer', 'in_use', 'other', '评价资格夹具', 'continue',
                  'submitted', NOW(3), 0, NOW(3), NOW(3))
          """, issueId, issueId, issueId, order, fixture.buyer.id());
      try {
        assertFalse(get(fixture, eligibility).path("canReview").asBoolean());
        assertPartition(fixture, Map.of("completed", 1));
      } finally {
        fixture.f.db.update("DELETE FROM order_issue_report WHERE id=?", issueId);
      }
      Map<String,Object> review = Map.of("businessType", "rental_order",
          "businessOrderId", order, "rating", 5, "tags", List.of());
      fixture.call("POST", "/api/me/order-reviews", review, fixture.supplier, null, 200);
      assertTrue(get(fixture, eligibility).path("canReview").asBoolean());
      assertEquals(order, get(fixture, FEED + "?view=pending_review").at("/items/0/id").asString());
      fixture.call("POST", "/api/me/order-reviews", review, fixture.buyer, null, 200);
      assertFalse(get(fixture, eligibility).path("canReview").asBoolean());
      assertPartition(fixture, Map.of("completed",1));
    } finally {
      delivery.cleanup(fixture);
    }
  }

  /** 一厂实收、另一厂关闭时，整批待退仅在全部可见，退款结束再归已关闭。 */
  @Test
  void unformedRefundIsProcessingUntilCompletion() throws Exception {
    D3BQuoteTest fixture = new D3BQuoteTest();
    try {
      fixture.start();
      fixture.secondFactory();
      String batch = fixture.submitQuoted(fixture.buyer, fixture.input);
      PaymentOrderMapper payments = fixture.f.app.getBean(PaymentOrderMapper.class);
      PaymentOrderDO payment = payments.selectPaymentByBatch(batch, false);
      List<ChannelSuborderDO> suborders = payments.selectSubordersByPayment(payment.id(), false);
      PaymentFact partial = new PaymentFact("test-app", "test-platform", payment.id(),
          List.of(fixture.cash(suborders.get(0), "SUCCESS"), fixture.cash(suborders.get(1), "CLOSED")), false);
      assertTrue(fixture.f.app.getBean(PaymentWorkTransaction.class).observe(batch, partial, true).refundBatch());
      com.mujian.backend.payment.service.UnformedBatchRefunds refunds =
          fixture.f.app.getBean(com.mujian.backend.payment.service.UnformedBatchRefunds.class);
      List<String> ids = refunds.reconcile(batch);
      assertEquals(1, ids.size());
      assertPartition(fixture, Map.of("processing", 1));
      assertEquals("refund_processing",get(fixture, FEED).at("/items/0/stageDetail").asString());
      fixture.completeRefund(ids.get(0));
      refunds.reconcile(batch);
      assertPartition(fixture, Map.of("closed", 1));
      assertEquals(batch, get(fixture, FEED + "?view=closed").at("/items/0/id").asString());
    } finally {
      fixture.stop();
    }
  }
}
