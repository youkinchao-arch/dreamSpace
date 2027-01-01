package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dreamspace.shared.images.ImageCatalog;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class ImagePromptLimitTest {
  @ParameterizedTest @ValueSource(strings={"text","reference"})
  void publishedLimitAppliesBeforePricingAndTicketLookup(String mode) {
    var redis=mock(StringRedisTemplate.class);
    UUID user=UUID.randomUUID(), model=UUID.randomUUID(), ticket=UUID.randomUUID();
    var offer=new ImageCatalog.Offer(model,1,1L,true,UUID.randomUUID(),UUID.randomUUID(),1,
        "示例","relay_image",true,null,null,true,800);
    var service=new ImageQuoteService(null,null,redis,null) {
      @Override long rate(UUID user) { return 1; }
      @Override ImageCatalog.Offer require(UUID modelId,String token,boolean lock) { return offer; }
    };
    String boundary="云".repeat(799)+"🌊";
    var over=input(model,mode,boundary+"山");
    assertEquals(800,assertThrows(GenerationTaskService.PromptTooLongException.class,
        ()->service.quote(user,over)).limit());
    assertEquals(800,assertThrows(GenerationTaskService.PromptTooLongException.class,
        ()->service.accept(user,over,ticket)).limit());
    verifyNoInteractions(redis);

    // The 800th code point is a surrogate pair. It must reach the regular ticket check.
    @SuppressWarnings("unchecked") ValueOperations<String,String> values=mock(ValueOperations.class);
    when(redis.opsForValue()).thenReturn(values);
    assertEquals("QUOTE_EXPIRED",assertThrows(ImageQuoteService.SelectionChangedException.class,
        ()->service.accept(user,input(model,mode,boundary),ticket)).code());
  }

  private static ImageQuoteService.Input input(UUID model,String mode,String prompt) {
    return new ImageQuoteService.Input(model,"1:1",mode,prompt,"默认","默认",1,
        mode.equals("reference")?"reference/"+UUID.randomUUID():null,null,null,null,null,null);
  }
}
