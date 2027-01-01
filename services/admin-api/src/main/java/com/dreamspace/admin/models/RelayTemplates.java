package com.dreamspace.admin.models;

import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.video.VideoProfile;
import java.util.List;
import java.util.Map;

import static com.dreamspace.shared.images.ModelDraft.*;

/** Compatibility contracts only: installing them never creates an offer, a credential or a visible preset. */
final class RelayTemplates {
  private RelayTemplates() {}

  static final List<Preset> ALL=List.of(
      image("I33","单张生图 · 模型默认尺寸"),
      image("I34","单张生图 · 固定 2K"),
      image("I35","Grok Imagine · 1K / 2K"),
      image("I36","Seedream · 1K / 1.5K / 2K"),
      image("I37","Seedream · 专用 2K"),
      image("I38","Qwen 2.1 · 基础尺寸"),
      image("I39","Z-Image · 1K / 2K"),
      video("V13","MiniMax H3 · 20 / 30 秒"),
      video("V14","Muse Video · 4 至 30 秒"));

  private static Preset image(String code,String title) {
    var a=ImageAdapter.preset(code,1);
    var modes=List.of(new Mode("text","文生图","只需提示词",Map.of(),Map.of(),null),
        new Mode("reference","参考图生成","使用一张 PNG 或 JPEG，尺寸由模型决定",a.profile().editFields(),Map.of("image",new Limit(1,1,null)),1));
    var d=new Definition(title,a.protocol(),"OpenAI Images · 逐张",a.model(),"ready",
        a.profile().sizedRelay()?"文生图按所选画幅传尺寸；单图编辑交给模型定尺寸。":"多张分次生成，尺寸由型号决定。",a.options(),modes,List.of("mode","resolution"));
    return new Preset(code,1,"image",title,d,0,null,1,false,0);
  }

  private static Preset video(String code,String title) {
    var v=VideoProfile.preset(code,1);
    var d=new Definition(title,v.protocol(),"视频任务",v.model(),"ready",v.modes().getFirst().note(),
        v.options(),v.modes(),List.of("mode","resolution","duration"));
    return new Preset(code,1,"video",title,d,0,null,1,false,0);
  }
}
