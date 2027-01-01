package com.dreamspace.shared.images;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PublishedImageParametersTest {
  @Test void automaticRatioUsesOfferedPresetsWithNoUpsell() {
    for(var profile: ImageProfile.values()) {
      if(!profile.options().get("ratio").contains("自动")) continue;
      for(String tier:profile.options().get("resolution"))
        assertEquals("auto",profile.size("自动",tier),profile.id());
    }
    assertEquals("1632x3808",Gpt26Parameters.size("9:21","4K"));
    assertEquals("1344x2016",Gpt26Parameters.size("2:3","2K"));
    assertThrows(IllegalArgumentException.class,()->Gpt26Parameters.size("自动","4K"));
  }

  @Test void existingDraftWithUnspecifiedFileLimitsGetsSafeEffectiveLimits() {
    var choice=new ModelDraft.Choice("reference",Map.of(),Map.of("image",
        new ModelDraft.Input(1,10,null,List.of(),null)),null,null);
    var gpt=ReferencePolicy.of(ImageAdapter.GPT26,choice);
    assertEquals(10,gpt.maxReferences());
    assertEquals(40_000_000,gpt.totalBytes());
    assertTrue(gpt.allowsFile("image/png",640,480,10_000_000));
    assertFalse(gpt.allowsFile("image/png",640,480,10_000_001));
    assertFalse(gpt.allowsFile("image/gif",640,480,100));
    var qwen=ReferencePolicy.of(ImageAdapter.QWEN,choice);
    assertEquals(3,qwen.maxReferences());
    assertEquals(30_000_000,qwen.totalBytes());
    assertFalse(qwen.allowsFile("image/png",6000,80,1000));
    var restricted=ReferencePolicy.of(ImageAdapter.GPT26,new ModelDraft.Choice("reference",Map.of(),
        Map.of("image",new ModelDraft.Input(1,5,null,List.of("PNG"),3)),2,4));
    assertEquals(2,restricted.maxReferences());
    assertEquals(4_000_000,restricted.totalBytes());
    assertFalse(restricted.allowsFile("image/jpeg",400,300,2));
    assertFalse(restricted.allowsFile("image/png",400,300,3_000_001));
  }

  @Test void sameProviderDoesNotImplySameCapabilities() {
    var plain=ImageAdapter.preset("I01",1);
    var extra=ImageAdapter.preset("I02",1);
    assertEquals(plain.model(),extra.model());
    assertNotEquals(plain.adapter(),extra.adapter());
    assertThrows(IllegalArgumentException.class,()->plain.profile().output(plain.options(),"high","webp"));
    assertEquals(Map.of("format","WebP","quality","中"),
        extra.profile().output(extra.options(),"medium","webp").priceFields());
    var limited=new java.util.HashMap<>(extra.options());
    limited.put("quality",List.of("低","中"));
    limited.put("format",List.of("JPEG"));
    assertEquals("jpeg",extra.profile().output(limited,"low",null).format());
    assertThrows(IllegalArgumentException.class,()->extra.profile().output(limited,"high","jpeg"));
    assertThrows(IllegalArgumentException.class,()->extra.profile().output(limited,"medium","png"));
    assertThrows(IllegalArgumentException.class,()->extra.profile().output(limited,null,"jpeg"));
    assertThrows(IllegalArgumentException.class,()->ImageProfile.GPT25.size("1:1","4K"));
    assertThrows(IllegalArgumentException.class,()->ImageProfile.GPT2.size("5:4","2K"));
    assertEquals("2048x1360",ImageProfile.GPT2_QUALITY.size("3:2","2K"));
    assertEquals("2016x1344",ImageProfile.GPT25_QUALITY.size("3:2","2K"));
    assertTrue(ImageProfile.GPT25_QUALITY.options().get("ratio").contains("自动"));
    assertNull(ImageProfile.GPT25.output(ImageProfile.GPT25.options(),null,null).quality());
  }

  @Test void exactModelAndProtocolAreRequired() {
    assertNull(ImageAdapter.preset("I17",1));
    assertNull(ImageAdapter.preset("I01",2));
    assertFalse(ImageAdapter.matches(ImageAdapter.GPT26,"openai_images","gpt-image-2.6"));
    assertFalse(ImageAdapter.matches(ImageAdapter.QWEN,"openai_images","qwen-image-3.0"));
    assertEquals("gpt-image-2.6-sunburst",ImageAdapter.preset("I03",1).model());
    assertEquals("qwen-image-3.0",ImageAdapter.preset("I26",1).model());
  }
}
