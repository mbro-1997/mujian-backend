package com.mujian.backend.simulation;

import static com.mujian.backend.common.enums.TradingOperation.*;
import static org.junit.jupiter.api.Assertions.*;

import com.mujian.backend.account.service.AccountContextService;
import com.mujian.backend.account.service.RuleAcceptanceService;
import com.mujian.backend.common.api.ApiFailure;
import com.mujian.backend.common.enums.TradingOperation;
import com.mujian.backend.common.support.Ids;
import com.mujian.backend.factory.dto.FactoryDtos.*;
import com.mujian.backend.factory.service.*;
import com.mujian.backend.infrastructure.payment.wechat.*;
import com.mujian.backend.order.dto.*;
import com.mujian.backend.order.service.*;
import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.service.*;
import com.mujian.backend.payment.vo.MerchantAccountVO;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@EnabledIfSystemProperty(named = "mj.simulation.verify", matches = "true")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"mj.trading.recovery-enabled=false", "mj.fulfillment.recovery-delay-ms=3600000"})
@ActiveProfiles("test")
@Transactional
class MobileSimulationTest {
  @org.springframework.boot.test.context.TestConfiguration
  static class TimeConfiguration {
    @org.springframework.context.annotation.Bean
    @org.springframework.context.annotation.Primary
    TestClock testClock() {
      return new TestClock();
    }
  }

  static class TestClock extends java.time.Clock {
    java.time.Duration offset = java.time.Duration.ZERO;

    public java.time.Instant instant() {
      return java.time.Instant.now().plus(offset);
    }

    public java.time.ZoneId getZone() {
      return java.time.ZoneOffset.UTC;
    }

    public java.time.Clock withZone(java.time.ZoneId zone) {
      return java.time.Clock.offset(java.time.Clock.system(zone), offset);
    }
  }

  @org.springframework.boot.test.web.server.LocalServerPort int port;
  @Autowired com.mujian.backend.common.security.SessionService sessions;
  @Autowired tools.jackson.databind.ObjectMapper json;

  // Use the normal admin filter chain and CSRF exchange. This fixture is local to the test.
  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
  void adminReviewsOnlyTheChannelApplication() throws Exception {
    String admin =
        db.queryForObject(
            "SELECT user_id FROM admin_account WHERE username='d1.admin'", String.class);
    String key = Ids.next();
    String id = channel.submit(key, json.createObjectNode(), "simulated");
    String session = sessions.create(admin, "admin").session().getId();
    try {
      String cookie = sessions.cookieName() + "=" + session;
      String base = "http://127.0.0.1:" + port + "/api/admin/";
      var client = java.net.http.HttpClient.newHttpClient();
      var response = java.net.http.HttpResponse.BodyHandlers.ofString();
      var request = java.net.http.HttpRequest.newBuilder().header("Cookie", cookie);
      var found =
          client.send(
              request
                  .uri(java.net.URI.create(base + "simulation/applications?search=" + key))
                  .GET()
                  .build(),
              response);
      assertEquals(200, found.statusCode(), found.body());
      assertEquals(key, json.readTree(found.body()).at("/data/0/requestNo").asString());
      var csrf =
          client.send(request.uri(java.net.URI.create(base + "auth/csrf")).GET().build(), response);
      String token = json.readTree(csrf.body()).at("/data/csrfToken").asString();
      var payload = Map.of("id", Long.parseLong(id), "action", "reject", "reason", "请补正测试材料");
      request
          .uri(java.net.URI.create(base + "simulation/decision"))
          .header("Content-Type", "application/json")
          .POST(
              java.net.http.HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
      assertEquals(403, client.send(request.build(), response).statusCode());
      var decided = client.send(request.header("X-CSRF-Token", token).build(), response);
      assertEquals(200, decided.statusCode(), decided.body());
      assertEquals("REJECTED", channel.query(id, key).state());
    } finally {
      sessions.revoke(session);
      db.update("DELETE FROM sim_applyment WHERE id=? AND request_no=?", id, key);
    }
  }

  @Autowired TestClock testClock;
  @Autowired RentalOrderCommands orders;
  @Autowired com.mujian.backend.delivery.service.OrderEvidence evidence;
  @Autowired com.mujian.backend.delivery.service.OutboundCommands outbound;
  @Autowired com.mujian.backend.delivery.service.HandoverCommands handover;
  @Autowired com.mujian.backend.delivery.service.ReturnChecks returns;
  @Autowired com.mujian.backend.delivery.service.ReturnClosure closure;
  @Autowired RefundExecution refunds;
  @Autowired com.mujian.backend.settlement.service.SettlementGeneration settlement;
  @Autowired com.mujian.backend.settlement.service.SettlementReader reader;
  @Autowired com.mujian.backend.settlement.job.SettlementRecovery sharingWorker;

  @Autowired SimulationAccounts accounts;
  @Autowired FactoryWechatOnboarding forms;
  @Autowired MerchantCommands sync;
  @Autowired SimulatedOnboarding channel;
  @Autowired MerchantReader merchants;
  @Autowired SimulatedPayments payments;
  @Autowired CheckoutQuotation quotes;
  @Autowired CheckoutSubmission checkout;
  @Autowired PaymentExecution execution;
  @Autowired JdbcTemplate db;

  @Autowired FactoryInvitationService invitations;
  @Autowired FactorySubmissionService applications;
  @Autowired FactoryCatalog catalog;
  @Autowired FactoryMaterials materials;
  @Autowired RuleAcceptanceService rules;
  @Autowired AccountContextService contexts;

  private byte[] sampleImage(int marker) throws Exception {
    var sample =
        new java.awt.image.BufferedImage(80, 80, java.awt.image.BufferedImage.TYPE_INT_RGB);
    sample.setRGB(marker, marker, 0xededed);
    var bytes = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(sample, "png", bytes);
    return bytes.toByteArray();
  }

  private MaterialInput material(String owner, String purpose) throws Exception {
    return new MaterialInput(
        "upload", materials.upload(owner, purpose, sampleImage(1)).uploadId(), null);
  }

  @Test
  void newFactoryReturnsToOriginalApplication() throws Exception {
    var consent =
        rules.current().stream()
            .map(r -> new RuleAcceptanceService.AcceptedRule(r.id(), r.ruleVersion()))
            .toList();
    UUID key = UUID.randomUUID();
    String first = accounts.create(key, consent);
    assertEquals(first, accounts.create(key, consent));
    String admin =
        db.queryForObject(
            "SELECT user_id FROM admin_account WHERE username='d1.admin'", String.class);
    var invite =
        invitations.create(admin, Ids.next(), new InvitationCreate(null, "账号切换验收"), Ids.next());
    invitations.claim(first, new ClaimRequest(invite.inviteCode()));
    var ids = List.of(catalog.options(first).items().get(0).id());
    var fields =
        new OnboardingFields(
            "测试工厂" + Ids.next().substring(0, 5),
            Ids.next().substring(0, 18).toUpperCase(Locale.ROOT),
            material(first, "factory_avatar"),
            material(first, "business_license"),
            List.of(material(first, "factory_photo")),
            "测试联系人",
            "测试地址",
            null,
            0,
            ids,
            List.of(),
            null);
    var factoryRules =
        catalog.rules(first).rules().stream()
            .map(r -> new AcceptedRule(r.documentId(), r.version(), r.contentHash()))
            .toList();
    var submitted =
        applications.onboarding(
            first, Ids.next(), new OnboardingSubmit(null, factoryRules, fields));
    String second = accounts.create(UUID.randomUUID(), consent);
    assertNotEquals(first, second);
    assertEquals(first, accounts.resolve(first));
    assertEquals("factory_pending", contexts.context(first).registrationStage());
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM factory_onboarding_audit WHERE applicant_user_id=? AND id=?",
            Integer.class,
            first,
            submitted.application().id()));
  }

  private TradingCommand cmd(String actor, TradingOperation op) {
    return new TradingCommand(actor, UUID.randomUUID().toString(), op, "a".repeat(64));
  }

  private MerchantAccountVO sync(String owner) {
    return sync.sync(cmd(owner, syncFactoryMerchantAccount), null);
  }

  private String apply(String owner) {
    var form = forms.form(owner);
    var row = merchants.owned(owner);
    String sample = "/9j/4AAQSkZJRg==";
    String front = forms.relay(owner, "legal-front", sample).reference(),
        back = forms.relay(owner, "legal-back", sample).reference();
    var application =
        new MerchantOnboardingDTO(
            row.version(),
            form.profileVersion(),
            "测试公司",
            "测试地址",
            forms.relay(owner, "license", sample).reference(),
            "测试",
            true,
            new MerchantOnboardingDTO.Person(
                "测试经办人", "310000200001010013", front, back, "2020-01-01", "长期"),
            "legal",
            null,
            "13800000000",
            "1002",
            "31",
            "3101",
            "10020001",
            "1234567890009");
    forms.submit(cmd(owner, startFactoryMerchantOnboarding), application);
    return forms.progress(owner).applymentId();
  }

  @Test
  void reviewAndTrade() throws Exception {
    String seller = accounts.resolve("supplier2"), buyer = accounts.resolve("demander");
    String id = apply(seller);
    long number = Long.parseLong(id);
    channel.decide(number, "reject", "补齐营业地址");
    assertEquals("rejected", sync(seller).accountStatus());
    assertEquals("补齐营业地址", forms.progress(seller).issues().get(0).reason());
    assertEquals(id, apply(seller));
    channel.decide(number, "verify", null);
    var progress = forms.progress(seller);
    channel.complete(progress.requestNo(), id, "verify");
    channel.decide(number, "approve", null);
    channel.complete(progress.requestNo(), id, "sign");
    assertEquals("pending", sync(seller).profitSharingStatus());
    String factory = merchants.factory(seller);
    // Use one copied checklist as a transaction-local fixture; restore all business rows by
    // rollback.
    String list =
        db.queryForObject(
            "SELECT c.id FROM rental_checklist c JOIN rental_checklist_item i ON"
                + " i.checklist_id=c.id JOIN prop_sku s ON s.id=i.sku_id WHERE c.owner_user_id=?"
                + " AND c.checklist_status='suspended' AND s.factory_id=? LIMIT 1",
            String.class,
            buyer,
            factory);
    db.update(
        "UPDATE rental_checklist SET checklist_status='suspended' WHERE owner_user_id=? AND"
            + " checklist_status='selecting'",
        buyer);
    db.update(
        "UPDATE rental_checklist SET"
            + " checklist_status='selecting',rental_start_date=CURRENT_DATE+INTERVAL 4"
            + " DAY,rental_end_date=CURRENT_DATE+INTERVAL 4 DAY,rental_days=1 WHERE id=?",
        list);
    db.update(
        "DELETE i FROM rental_checklist_item i JOIN prop_sku s ON s.id=i.sku_id WHERE"
            + " i.checklist_id=? AND s.asset_type!='B_CONSUMABLE'",
        list);
    db.update("UPDATE rental_checklist_item SET quantity=1 WHERE checklist_id=?", list);
    var address =
        db.queryForMap(
            "SELECT id,version FROM shipping_address WHERE user_id=? AND address_status='active'"
                + " LIMIT 1",
            buyer);
    var quoteInput =
        new CheckoutDtos.QuoteInput(
            list,
            db.queryForObject(
                "SELECT version FROM rental_checklist WHERE id=?", Integer.class, list),
            address.get("id").toString(),
            ((Number) address.get("version")).intValue(),
            null,
            List.of(new CheckoutDtos.DeliveryChoice(factory, "self_pickup", "user_return", null)));
    assertEquals(
        "MERCHANT_NOT_READY",
        assertThrows(ApiFailure.class, () -> quotes.quote(buyer, quoteInput)).reason);
    channel.decide(number, "sharing", null);
    assertEquals("active", sync(seller).profitSharingStatus());
    var quote = quotes.quote(buyer, quoteInput);
    var result =
        checkout.submit(cmd(buyer, submitCheckout), new CheckoutDtos.Submit(quote.quoteToken()));
    assertNotNull(result.parameters());
    assertTrue(result.batch().orderIds().isEmpty());
    String prepay = result.parameters().packageValue().substring("prepay_id=".length());
    payments.confirm(buyer, prepay);
    payments.confirm(buyer, prepay);
    db.update(
        "UPDATE payment_order SET next_attempt_at=NOW(3) WHERE id=?",
        result.batch().payment().id());
    execution.execute(result.batch().id());
    execution.execute(result.batch().id());
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM rental_order WHERE checkout_batch_id=?",
            Integer.class,
            result.batch().id()));
    assertEquals(
        0,
        db.queryForObject(
            "SELECT COUNT(*) FROM factory_settlement_detail WHERE factory_id=?",
            Integer.class,
            factory));
    String order =
        db.queryForObject(
            "SELECT id FROM rental_order WHERE checkout_batch_id=?",
            String.class,
            result.batch().id());
    String item =
        db.queryForObject(
            "SELECT id FROM rental_order_item WHERE rental_order_id=?", String.class, order);
    orders.factory(cmd(seller, acceptFactoryOrder), order, 0, null);
    java.util.List<com.mujian.backend.delivery.dto.EvidenceDtos.Input> photos = new ArrayList<>();
    for (int n = 0; n < 3; n++) {
      var upload =
          evidence.upload(
              seller,
              order,
              com.mujian.backend.common.enums.FulfillmentRole.factory,
              com.mujian.backend.common.enums.EvidenceNode.outbound,
              sampleImage(n));
      photos.add(
          new com.mujian.backend.delivery.dto.EvidenceDtos.Input(
              upload.receiptId(),
              com.mujian.backend.common.enums.EvidenceNode.outbound,
              "overall",
              null,
              null,
              null,
              null,
              null));
    }
    evidence.attach(
        cmd(seller, factoryAttachEvidence),
        order,
        com.mujian.backend.common.enums.FulfillmentRole.factory,
        new com.mujian.backend.delivery.dto.EvidenceDtos.Attach(0, photos));
    outbound.quantity(
        cmd(seller, setOutboundQuantity),
        order,
        new com.mujian.backend.delivery.dto.FulfillmentDtos.QuantityInput(1, item, 1));
    handover.dispatch(cmd(seller, confirmOutbound), order, 2);
    handover.receive(cmd(buyer, confirmReceipt), order, 0);
    var checked =
        returns.quantity(
            cmd(seller, setReturnQuantity),
            order,
            new com.mujian.backend.delivery.dto.FulfillmentDtos.QuantityInput(0, item, 1));
    var closed =
        closure.confirm(cmd(seller, confirmReturn), order, checked.resourceVersion(), null);
    for (String refund : closed.refundIds()) {
      refunds.execute(refund);
      refunds.execute(refund);
    }
    closure.reconcile(order);
    testClock.offset = java.time.Duration.ofDays(2);
    settlement.generate(factory);
    String chain =
        db.queryForObject(
            "SELECT id FROM wechat_profit_sharing_order WHERE rental_order_id=?",
            String.class,
            order);
    for (int n = 0; n < 6; n++) {
      testClock.offset = testClock.offset.plusHours(1);
      sharingWorker.run(chain);
    }
    String batch =
        db.queryForObject(
            "SELECT settlement_batch_id FROM wechat_profit_sharing_order WHERE id=? AND"
                + " sharing_status='success'",
            String.class,
            chain);
    assertTrue(
        Long.parseLong(reader.detail(seller, false, batch).summary().factorySettleFen()) > 0);
    assertEquals(
        1,
        db.queryForObject(
            "SELECT COUNT(*) FROM factory_settlement_detail WHERE rental_order_id=? AND"
                + " detail_status='settled'",
            Integer.class,
            order));
    testClock.offset = java.time.Duration.ZERO;
  }
}
