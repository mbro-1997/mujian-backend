package com.mujian.backend.order.mapper;

import com.mujian.backend.order.dto.RentalOrderFeedQuery;
import com.mujian.backend.order.projection.RentalOrderFeedRow;
import com.mujian.backend.order.projection.RentalOrderFeedStageCount;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RentalOrderFeedMapper {
  /** 只读符合条件的本人未成单批次页。 */
  List<RentalOrderFeedRow> selectBatchPage(@Param("query") RentalOrderFeedQuery query);

  /** 统计同口径未成单批次。 */
  long countBatchRecords(@Param("query") RentalOrderFeedQuery query);

  /** 读取本人正式订单分类页。 */
  List<RentalOrderFeedRow> selectOrderPage(@Param("query") RentalOrderFeedQuery query);

  /** 统计同口径正式订单。 */
  long countOrderRecords(@Param("query") RentalOrderFeedQuery query);

  /** 合并两个来源后统一排序分页。 */
  List<RentalOrderFeedRow> selectMixedPage(@Param("query") RentalOrderFeedQuery query);

  /** 统计混合来源总数，不重复计入已成单批次。 */
  long countMixedRecords(@Param("query") RentalOrderFeedQuery query);

  /** 按本人主分类一次分组计算角标。 */
  List<RentalOrderFeedStageCount> selectStageCounts(@Param("query") RentalOrderFeedQuery query);
}
