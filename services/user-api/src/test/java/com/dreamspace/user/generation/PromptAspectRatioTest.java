package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PromptAspectRatioTest {
  @ParameterizedTest
  @ValueSource(strings={"画面比例 9:16，自然人像", "生成一张单张 9:16 竖版、真实感照片", "aspect ratio: 9:16 portrait", "--ar 9:16", "宽高比为18：32", "生成9:16图片", "生成9:16的照片"})
  void explicitPromptWins(String prompt) { assertEquals("9:16",PromptAspectRatio.resolve(prompt,"16:9")); }
  @Test void automaticMeansModelUnlessThePromptNamesAShape() {
    var allowed=List.of("自动","16:9","9:16","3:2","4:5");
    for(String p:List.of("午后光线","10:30 开门","钟指向 9:16","12:30:45 关门"))
      assertEquals("自动",PromptAspectRatio.decide(p,"自动",allowed,"自动").ratio(),p);
    for(String p:List.of("海报 9:16","9:16","竖图，1080×1920","--ar 9:16"))
      assertEquals("9:16",PromptAspectRatio.decide(p,"自动",allowed,"自动").ratio(),p);
    assertEquals("16:9",PromptAspectRatio.decide("横幅 1920x1080","自动",allowed,"自动").ratio());
  }
  @Test void noExplicitRatioUsesSelection() { assertEquals("16:9",PromptAspectRatio.resolve("09:16拍照，数字1:2并非画面参数","16:9")); }
  @Test void repeatedSameRatioAllowed() { assertEquals("9:16",PromptAspectRatio.resolve("比例9:16；9:16竖版","1:1")); }
  @Test void conflictingRatiosAndUnsupportedImagePresetsAreExplained() {
    var open = java.util.List.of("1:1","4:3","3:4");
    for (var text : java.util.List.of("画幅 3:4 和 1:1", "aspect ratio 1:1 and 3:4"))
      assertEquals(new PromptAspectRatio.Decision("4:3",false,"conflicting"),PromptAspectRatio.decide(text,"4:3",open,"4:3"));
    assertEquals(new PromptAspectRatio.Decision("4:3",false,"unsupported"),PromptAspectRatio.decide("画幅4:5","4:3",open,"4:3"));
  }
  @ParameterizedTest
  @ValueSource(strings={"约4:5竖版\n采用约4:5竖版", "画幅 4：5，比例 8:10", "aspect ratio: 4:5 portrait", "--ar 4:5",
      "画面比例：4:5", "宽高比：1600：2000", "aspect ratio:4:5", "比例4:5或8:10"})
  void recognizesFourByFive(String prompt) {
    assertEquals("4:5", PromptAspectRatio.resolve(prompt,"智能"));
    assertEquals("4:5", PromptAspectRatio.resolve(prompt,"16:9"));
  }

  @ParameterizedTest
  @ValueSource(strings={"比例9:16，画幅16:9", "画面比例 5:7", "比例 4:5，比例 5:7", "5:7图片，比例4:5",
      "aspect ratio: 1044:1507", "--ar 1:999999999", "比例 0:5", "比例 1.2:1", "比例 999999999999999:1", "12:30:45，拍摄 3 个场景",
      "画幅4:5或16:9", "5:7 / 4:5竖版", "aspect ratio 4:5 or 3:4", "比例 4:5.6", "12:04:05照片", "12:4:5图片"})
  void ambiguousOrUnrecognizedRatiosKeepThePanelSetting(String prompt) {
    assertEquals("智能", PromptAspectRatio.resolve(prompt, "智能"));
    assertEquals("1:1", PromptAspectRatio.resolve(prompt, "1:1"));
    assertEquals("4:5", PromptAspectRatio.resolve(prompt, "4:5"));
  }

  @Test void anUnknownPanelValueNeverPreventsSubmission() {
    for (String ratio : new String[]{null, "", " ", "5:4", "1:999", "unrecognized", "9".repeat(8_000)}) {
      assertEquals("智能", PromptAspectRatio.resolve("夜景", ratio));
      assertEquals("智能", PromptAspectRatio.resolve("画面比例 5:7", ratio));
      assertEquals("9:16", PromptAspectRatio.resolve("画面比例 9:16", ratio));
    }
  }

  @Test void extremeInputCannotOverflowOrOverrideThePanel() {
    String digits = "9".repeat(3_990);
    assertEquals("16:9", PromptAspectRatio.resolve("画幅 " + digits + ":" + digits, "16:9"));
    assertEquals("智能", PromptAspectRatio.resolve("比例 1600:2000 或 123456789:1", null));
    assertEquals("4:5", PromptAspectRatio.resolve("雪山", " 1600：2000 "));
  }
}
