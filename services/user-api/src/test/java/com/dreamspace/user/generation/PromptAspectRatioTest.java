package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PromptAspectRatioTest {
  @ParameterizedTest
  @ValueSource(strings={"画面比例 9:16，自然人像", "生成一张单张 9:16 竖版、真实感照片", "aspect ratio: 9:16 portrait", "--ar 9:16", "宽高比为18：32", "生成9:16图片", "生成9:16的照片"})
  void explicitPromptWins(String prompt) { assertEquals("9:16",PromptAspectRatio.resolve(prompt,"16:9")); }
  @Test void noExplicitRatioUsesSelection() { assertEquals("16:9",PromptAspectRatio.resolve("09:16拍照，数字1:2并非画面参数","16:9")); }
  @Test void repeatedSameRatioAllowed() { assertEquals("9:16",PromptAspectRatio.resolve("比例9:16；9:16竖版","1:1")); }
  @Test void conflictsRejected() { assertThrows(GenerationTaskService.InvalidTaskException.class,() -> PromptAspectRatio.resolve("比例9:16，画幅16:9","1:1")); }
  @Test void unsupportedRejected() { assertThrows(GenerationTaskService.InvalidTaskException.class,() -> PromptAspectRatio.resolve("画面比例 5:7","1:1")); }
}
