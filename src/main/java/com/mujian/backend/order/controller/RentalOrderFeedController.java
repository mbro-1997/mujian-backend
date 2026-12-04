package com.mujian.backend.order.controller;

import com.mujian.backend.common.api.ApiResponse;
import com.mujian.backend.common.api.PageQuery;
import com.mujian.backend.common.api.PageResult;
import com.mujian.backend.common.base.BaseController;
import com.mujian.backend.common.enums.RentalOrderFeedView;
import com.mujian.backend.order.dto.RentalOrderFeedQuery;
import com.mujian.backend.order.service.RentalOrderFeedService;
import com.mujian.backend.order.service.TradingHttp;
import com.mujian.backend.order.vo.RentalOrderFeedCard;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/rental-order-feed")
public class RentalOrderFeedController extends BaseController {
  private final TradingHttp tradingHttp;
  private final RentalOrderFeedService rentalOrderFeedService;

  /** 复用交易会话和租赁方订单读取服务。 */
  public RentalOrderFeedController(TradingHttp tradingHttp, RentalOrderFeedService rentalOrderFeedService) {
    this.tradingHttp = tradingHttp;
    this.rentalOrderFeedService = rentalOrderFeedService;
  }

  /** 校验筛选与分页，从当前登录会话取得买家身份。 */
  @GetMapping
  public ApiResponse<PageResult<RentalOrderFeedCard>> page(
      HttpServletRequest request, @RequestParam(required = false) String view,
      @RequestParam(required = false) String keyword, @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer pageSize) {
    String actor = tradingHttp.actor(request);
    RentalOrderFeedView selectedView = RentalOrderFeedView.parse(view);
    String search = RentalOrderFeedQuery.normalizeKeyword(keyword);
    PageQuery paging = PageQuery.of(page, pageSize);
    return success(request, rentalOrderFeedService.page(actor, selectedView, search, paging));
  }

  /** 为「我的」一次返回全部分类角标，支持与列表相同的关键字。 */
  @GetMapping("/counts")
  public ApiResponse<Map<String, Long>> counts(
      HttpServletRequest request, @RequestParam(required = false) String keyword) {
    String actor = tradingHttp.actor(request);
    return success(request, rentalOrderFeedService.counts(actor, RentalOrderFeedQuery.normalizeKeyword(keyword)));
  }
}
