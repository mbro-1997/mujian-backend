package com.mujian.backend.factory.service;

import static com.mujian.backend.common.support.D2Values.missing;

import com.mujian.backend.factory.mapper.FactoryProfileMapper;
import com.mujian.backend.infrastructure.storage.PrivateMaterialStore;
import com.mujian.backend.infrastructure.wechat.QrImage;
import com.mujian.backend.infrastructure.wechat.WechatGateway;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 推广和进件共用正式店铺码，按工厂行串行生成并持久化对象键。 */
@Service
public class FactoryStoreCode {
  public static final String PAGE = "pages/custom/factory";
  private final FactoryProfileMapper profiles;
  private final WechatGateway wechat;
  private final PrivateMaterialStore storage;

  private final boolean mobileTest;

  public FactoryStoreCode(FactoryProfileMapper profiles, WechatGateway wechat, PrivateMaterialStore storage, Environment environment) {
    this.mobileTest = environment.matchesProfiles("test");
    this.profiles = profiles;
    this.wechat = wechat;
    this.storage = storage;
  }

  @Transactional
  public String getOrCreate(String factoryId) {
    var row = profiles.selectStoreCodeForUpdate(factoryId);
    if (row == null) throw missing();
    String version = mobileTest ? "develop" : "release";
    String key = "factory/store-codes/" + version + "/" + factoryId + ".png";
    if (key.equals(row.storageKey())) return key;
    byte[] png = QrImage.png(wechat.miniCode(factoryId, PAGE, version));
    storage.put(key, png, "image/png", Map.of("purpose", "factory-store-code"));
    if (profiles.updateStoreCode(factoryId, key) != 1) throw missing();
    return key;
  }
}
