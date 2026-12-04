package com.mujian.backend.order.service.impl;

import static com.mujian.backend.common.support.D2Values.now;
import static com.mujian.backend.common.support.D2Values.time;

import com.mujian.backend.common.api.PageQuery;
import com.mujian.backend.common.api.PageResult;
import com.mujian.backend.common.enums.RentalOrderFeedAction;
import com.mujian.backend.common.enums.RentalOrderFeedDetail;
import com.mujian.backend.common.enums.RentalOrderFeedLabel;
import com.mujian.backend.common.enums.RentalOrderFeedStage;
import com.mujian.backend.common.enums.RentalOrderFeedView;
import com.mujian.backend.common.enums.TradingState;
import com.mujian.backend.common.support.D2Codes;
import com.mujian.backend.order.dto.RentalOrderFeedQuery;
import com.mujian.backend.order.mapper.RentalOrderFeedMapper;
import com.mujian.backend.order.projection.RentalOrderFeedRow;
import com.mujian.backend.order.projection.RentalOrderFeedStageCount;
import com.mujian.backend.order.service.RentalOrderFeedService;
import com.mujian.backend.order.service.TradingAccess;
import com.mujian.backend.order.vo.RentalOrderFeedCard;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RentalOrderFeedServiceImpl implements RentalOrderFeedService {
  private final TradingAccess tradingAccess;
  private final RentalOrderFeedMapper rentalOrderFeedMapper;
  private final Clock clock;

  /** 复用交易的身份、持久化及北京时间。 */
  public RentalOrderFeedServiceImpl(
      TradingAccess tradingAccess, RentalOrderFeedMapper rentalOrderFeedMapper, Clock clock) {
    this.tradingAccess = tradingAccess;
    this.rentalOrderFeedMapper = rentalOrderFeedMapper;
    this.clock = clock;
  }

  /** 按分类选择来源，记录总数与当页卡片在同一数据库快照、同一业务时刻读取。 */
  @Override
  public PageResult<RentalOrderFeedCard> page(
      String actor, RentalOrderFeedView view, String keyword, PageQuery page) {
    boolean active = D2Codes.CODE_ACTIVE.equals(tradingAccess.buyer(actor).userStatus());
    boolean checksPayment = view == RentalOrderFeedView.PENDING_PAYMENT || view == RentalOrderFeedView.ALL;
    boolean canStartPayment = checksPayment && active && !tradingAccess.hasOutstandingCompensation(actor);
    RentalOrderFeedQuery query =
        new RentalOrderFeedQuery(actor, view, keyword, now(clock), active, canStartPayment, page);
    long total;
    List<RentalOrderFeedRow> rows = List.of();
    switch (view) {
      case PENDING_PAYMENT -> {
        total = rentalOrderFeedMapper.countBatchRecords(query);
        if (page.offset() < total) rows = rentalOrderFeedMapper.selectBatchPage(query);
      }
      case ALL, CLOSED -> {
        total = rentalOrderFeedMapper.countMixedRecords(query);
        if (page.offset() < total) rows = rentalOrderFeedMapper.selectMixedPage(query);
      }
      case PENDING_ACCEPTANCE, PENDING_RECEIPT, RENTING, RETURNING, PENDING_REVIEW, COMPLETED -> {
        total = rentalOrderFeedMapper.countOrderRecords(query);
        if (page.offset() < total) rows = rentalOrderFeedMapper.selectOrderPage(query);
      }
      default -> throw new IllegalStateException("未配置查询来源的订单分类 " + view);
    }
    List<RentalOrderFeedCard> cards = new ArrayList<>(rows.size());
    for (RentalOrderFeedRow row : rows) {
      List<String> labels = new ArrayList<>();
      if (TradingState.processing.name().equals(row.refundStatus())
          || RentalOrderFeedDetail.REFUND_PROCESSING.code().equals(row.stageDetail())) {
        labels.add(RentalOrderFeedLabel.REFUND_IN_PROGRESS.code());
      } else if (TradingState.failed.name().equals(row.refundStatus())) {
        labels.add(RentalOrderFeedLabel.REFUND_FAILED.code());
      } else if (TradingState.partial_refunded.name().equals(row.refundStatus())
          || TradingState.full_refunded.name().equals(row.refundStatus())
          || RentalOrderFeedDetail.REFUNDED_CLOSED.code().equals(row.stageDetail())) {
        labels.add(RentalOrderFeedLabel.REFUNDED.code());
      }
      if (RentalOrderFeedDetail.OVERDUE.code().equals(row.stageDetail())) {
        labels.add(RentalOrderFeedLabel.OVERDUE.code());
      }
      if (row.openClaim()) labels.add(RentalOrderFeedLabel.CLAIM.code());
      if (row.openArbitration()) labels.add(RentalOrderFeedLabel.ARBITRATION.code());
      List<String> actions = new ArrayList<>();
      actions.add(RentalOrderFeedAction.VIEW_DETAIL.code());
      if (RentalOrderFeedStage.PENDING_PAYMENT.code().equals(row.stage())) {
        actions.add(RentalOrderFeedAction.PAY.code());
      } else if (RentalOrderFeedStage.PENDING_REVIEW.code().equals(row.stage())) {
        actions.add(RentalOrderFeedAction.SUBMIT_REVIEW.code());
      }
      cards.add(new RentalOrderFeedCard(
          row.recordType(), row.id(), row.recordNo(), row.version(), time(row.createdAt()),
          row.amountFen(), row.stage(), row.stageDetail(), List.copyOf(labels), List.copyOf(actions)));
    }
    return PageResult.of(cards, total, page);
  }

  /** 在数据库按主分类汇总；全部包含仅展示处理进度的批次。 */
  @Override
  public Map<String, Long> counts(String actor, String keyword) {
    boolean active = D2Codes.CODE_ACTIVE.equals(tradingAccess.buyer(actor).userStatus());
    boolean canStartPayment = active && !tradingAccess.hasOutstandingCompensation(actor);
    RentalOrderFeedQuery query = new RentalOrderFeedQuery(actor, RentalOrderFeedView.ALL, keyword,
        now(clock), active, canStartPayment, null);
    Map<String, Long> counts = new LinkedHashMap<>();
    for (RentalOrderFeedStage stage : RentalOrderFeedStage.values()) counts.put(stage.code(), 0L);
    long all = 0L;
    for (RentalOrderFeedStageCount row : rentalOrderFeedMapper.selectStageCounts(query)) {
      if (counts.replace(row.stage(), row.recordCount()) == null) {
        throw new IllegalStateException("未登记的订单主分类 " + row.stage());
      }
      all += row.recordCount();
    }
    counts.put(RentalOrderFeedView.ALL.code(), all);
    return counts;
  }
}
