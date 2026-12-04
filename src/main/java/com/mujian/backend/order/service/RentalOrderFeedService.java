package com.mujian.backend.order.service;

import com.mujian.backend.common.api.PageQuery;
import com.mujian.backend.common.api.PageResult;
import com.mujian.backend.common.enums.RentalOrderFeedView;
import com.mujian.backend.order.vo.RentalOrderFeedCard;
import java.util.Map;

public interface RentalOrderFeedService {
  /** 读取本人指定分类的一页订单或结算批次。 */
  PageResult<RentalOrderFeedCard> page(String actor, RentalOrderFeedView view, String keyword, PageQuery page);

  /** 汇总相同归类规则下的本人记录数，包含数量为零的分类。 */
  Map<String, Long> counts(String actor, String keyword);
}
