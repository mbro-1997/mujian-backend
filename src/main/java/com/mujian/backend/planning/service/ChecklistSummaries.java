package com.mujian.backend.planning.service;

import com.mujian.backend.planning.projection.ChecklistItemBudgetProjection;
import com.mujian.backend.planning.projection.ChecklistSummaryProjection;
import static com.mujian.backend.common.support.D2Values.*;
import static com.mujian.backend.planning.utils.PlanningValues.*;

import com.mujian.backend.planning.domain.SnapshotV1;
import com.mujian.backend.planning.mapper.ChecklistMapper;
import com.mujian.backend.planning.vo.PlanningViews.ChecklistSummary;
import java.math.BigInteger;
import java.util.*;
import org.springframework.stereotype.Service;

/** 列表与当前清单共用的冻结预算摘要，不承诺库存。 */
@Service
public class ChecklistSummaries {
  private final ChecklistMapper checklistMapper;
  private final PlanningSnapshots planningSnapshots;

  /** 使用同一批量成员查询。 */
  public ChecklistSummaries(ChecklistMapper checklistMapper, PlanningSnapshots planningSnapshots) {
    this.checklistMapper = checklistMapper;
    this.planningSnapshots = planningSnapshots;
  }

  /** 批量组装清单摘要，避免逐清单读成员。 */
  public List<ChecklistSummary> summaries(List<ChecklistSummaryProjection> checklists) {
    List<String> ids = new ArrayList<>();
    for (ChecklistSummaryProjection checklist : checklists) ids.add(checklist.id());
    Map<String, List<ChecklistItemBudgetProjection>> itemsByChecklist = new HashMap<>();
    if (!ids.isEmpty()) {
      for (ChecklistItemBudgetProjection item :
          checklistMapper.selectChecklistBudgetItemsByIds(ids)) {
        List<ChecklistItemBudgetProjection> items = itemsByChecklist.get(item.checklistId());
        if (items == null) {
          items = new ArrayList<>();
          itemsByChecklist.put(item.checklistId(), items);
        }
        items.add(item);
      }
    }
    List<ChecklistSummary> summaries = new ArrayList<>();
    for (ChecklistSummaryProjection checklist : checklists) {
      List<ChecklistItemBudgetProjection> items =
          itemsByChecklist.getOrDefault(checklist.id(), List.of());
      BigInteger quantity = BigInteger.ZERO;
      int daily = 0, deposit = 0;
      for (ChecklistItemBudgetProjection item : items) {
        SnapshotV1 snapshotV1 =
            planningSnapshots.read(item.skuSnapshotJson(), item.skuId(), item.factoryId());
        quantity = quantity.add(BigInteger.valueOf(item.quantity()));
        daily =
            add(
                daily,
                multiply(snapshotV1.prices().dailyRentPriceFen(), item.quantity(), 1));
        deposit =
            add(
                deposit,
                multiply(snapshotV1.prices().depositAmountFen(), item.quantity(), 1));
      }
      summaries.add(
          new ChecklistSummary(
              checklist.id(),
              checklist.checklistName(),
              checklist.rentalStartDate().toString(),
              checklist.rentalEndDate().toString(),
              checklist.rentalDays(),
              checklist.checklistStatus(),
              checklist.version(),
              checklist.sourceType(),
              checklist.sourceSchemeId(),
              checklist.currentCheckoutBatchId(),
              items.size(),
              quantity.toString(),
              daily,
              deposit,
              time(checklist.createdAt()),
              time(checklist.updatedAt())));
    }
    return summaries;
  }
}
