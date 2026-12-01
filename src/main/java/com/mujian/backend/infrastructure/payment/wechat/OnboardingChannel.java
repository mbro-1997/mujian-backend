package com.mujian.backend.infrastructure.payment.wechat;

import com.mujian.backend.payment.dto.MerchantOnboardingDTO;
import com.mujian.backend.payment.vo.MerchantOnboardingVO.*;
import java.util.Map;
import tools.jackson.databind.node.ObjectNode;

public interface OnboardingChannel {
  static String imageFile(byte[] bytes) {
    boolean jpeg =
        bytes.length >= 3
            && bytes[0] == (byte) 255
            && bytes[1] == (byte) 216
            && bytes[2] == (byte) 255;
    boolean png =
        bytes.length >= 8
            && java.util.Arrays.equals(
                bytes, 0, 8, new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10}, 0, 8);
    if ((!jpeg && !png) || bytes.length > 2 * 1024 * 1024)
      throw com.mujian.backend.common.api.ApiFailure.invalid();
    return jpeg ? "document.jpg" : "document.png";
  }

  String upload(byte[] bytes);

  ObjectNode application(
      MerchantOnboardingDTO input,
      String credit,
      String license,
      String shop,
      String storeMedia,
      Bank bank,
      Option branch,
      Map<String, String> media,
      String serial);

  boolean configured();

  String platformSerial();

  String submit(String requestNo, ObjectNode application, String serial);

  Progress progress(String applymentId, String requestNo);
}
