package com.mujian.backend.infrastructure.payment.wechat;

import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.util.List;

public interface BankDirectory {
  List<Bank> banks();

  List<Option> provinces();

  List<Option> cities(String province);

  List<Option> branches(String bank, String city);
}
