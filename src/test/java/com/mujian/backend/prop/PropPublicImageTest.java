package com.mujian.backend.prop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.mujian.backend.infrastructure.storage.PrivateMaterialStore;
import com.mujian.backend.prop.service.impl.PropMaterialServiceImpl;
import com.mujian.backend.prop.vo.PublicImageViewVO;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PropPublicImageTest {
  /** 固定时钟验证公开图版本地址与私有图120秒签名。 */
  @Test
  void publicImageHashAndExpiryKeepPrivatePolicySeparate() {
    PrivateMaterialStore privateMaterialStore = mock(PrivateMaterialStore.class);
    Instant now = Instant.parse("2026-11-05T12:00:00.123Z");
    String key = "dev/d2-c/props/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    when(privateMaterialStore.sign(eq(key), any())).thenReturn("https://example.invalid/signed");
    PropMaterialServiceImpl propMaterialServiceImpl =
        new PropMaterialServiceImpl(
            null,
            null,
            null,
            null,
            privateMaterialStore,
            null,
            Clock.fixed(now, ZoneOffset.UTC),
            null, new com.mujian.backend.prop.service.PublicPropImages(privateMaterialStore,
                new org.springframework.mock.env.MockEnvironment().withProperty("mj.cos.public-base-url","https://images.example.test")) );
    PublicImageViewVO publicImageViewVO = propMaterialServiceImpl.publicImage(key);
    assertEquals(publicImageViewVO, propMaterialServiceImpl.publicImage(key));
    assertTrue(publicImageViewVO.url().endsWith("/large.jpg"));
    assertTrue(publicImageViewVO.thumbnailUrl().endsWith("/thumb.jpg"));
    assertFalse(publicImageViewVO.url().contains("?"));
    assertNotEquals(publicImageViewVO, propMaterialServiceImpl.publicImage(key.replace("bbbb", "cccc")));
    assertThrows(RuntimeException.class, () -> propMaterialServiceImpl.publicImage("dev/d2-a/verification/realname/" + key));
    verifyNoInteractions(privateMaterialStore);
    assertEquals("2026-11-05T20:02:00.123+08:00", propMaterialServiceImpl.sign(key).getExpiresAt());
    verify(privateMaterialStore).sign(key, now.plusSeconds(120));
    assertNull(propMaterialServiceImpl.publicImage(null));
  }
}
