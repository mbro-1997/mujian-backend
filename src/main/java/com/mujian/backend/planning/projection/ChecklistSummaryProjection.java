package com.mujian.backend.planning.projection;

import com.mujian.backend.planning.domain.RentalChecklistDO;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 计算清单列表摘要所需的清单属性。 */
public record ChecklistSummaryProjection(
    String id,
    String checklistName,
    LocalDate rentalStartDate,
    LocalDate rentalEndDate,
    int rentalDays,
    String checklistStatus,
    int version,
    String sourceType,
    String sourceSchemeId,
    String currentCheckoutBatchId,
    LocalDateTime createdAt,
    LocalDateTime updatedAt) {
  /** 当前清单已取得完整记录，直接复用它生成摘要。 */
  public static ChecklistSummaryProjection from(RentalChecklistDO checklist) {
    return new ChecklistSummaryProjection(
        checklist.id(),
        checklist.checklistName(),
        checklist.rentalStartDate(),
        checklist.rentalEndDate(),
        checklist.rentalDays(),
        checklist.checklistStatus(),
        checklist.version(),
        checklist.sourceType(),
        checklist.sourceSchemeId(),
        checklist.currentCheckoutBatchId(),
        checklist.createdAt(),
        checklist.updatedAt());
  }
}
