import { draftFromWork, workSettings, fileDescription, imageMime, imageExtension, downloadWork } from './work-image.js';
import { numberParam, dateHtml, numberHtml, errorText, errorHtml, ledgerDescription, t, h, attrMessage, bindText, bindAttr, getLocale, setLocale, onLocaleChange, refreshMessages, formatDate, formatNumber, displayValue, apiError, apiMessage, UiError } from './i18n.js';
import { createPaymentUi, paymentReturnOrder, paypalReturnContext } from './payment-ui.js';
import { mountPersonalHome } from './personal-home.js';
import { mountPublicAuthor, publicInspiration, authorRouteId, isOwnAuthor, escapePublicText, pixelDimensions } from './public-author.js';
import { creditHistoryDateRange, creditHistorySize } from './credit-history.js';
import { mountDateRangePicker } from '../../../packages/ui/date-range-picker.js';
import { IMAGE_RATIOS, IMAGE_RESOLUTIONS, IMAGE_COUNTS, IMAGE_QUALITIES, IMAGE_FORMATS,
  newGenerationDraft, draftFromTask, normalizedSettings, priceTier, estimatedPoints } from './generation-parameters.js';
import { mountGenerationPicker } from './generation-picker.js';
import { createReferenceUpload } from './reference-upload.js';

const MAX_PROMPT_LENGTH = 8000;

function observeComposerSpace(timeline, composer, signal) {
  // A reflow can move the end before ResizeObserver fires. Remember the actual
  // last item, not a boolean, so changing sessions never inherits the old pin.
  let pinned = null;
  let width = timeline.clientWidth;
  let height = timeline.clientHeight;
  const atEnd = () => timeline.scrollHeight - timeline.clientHeight - timeline.scrollTop <= 2;
  function rememberEnd() {
    pinned = !composer.parentElement.classList.contains('is-empty') && atEnd() ? timeline.lastElementChild : null;
  }
  function alignEnd() {
    if (pinned && pinned === timeline.lastElementChild) {
      timeline.scrollTop = timeline.scrollHeight - timeline.clientHeight;
    }
  }
  const observer = new ResizeObserver(() => {
    const cardHeight = composer.offsetHeight;
    if (!cardHeight) return;
    if (composer.classList?.contains('detail-composer')) {
      document.querySelector('.detail-layout').style.setProperty('--quick-height', cardHeight + 'px');
      return;
    }
    width = timeline.clientWidth;
    height = timeline.clientHeight;
    if (!pinned || pinned !== timeline.lastElementChild) rememberEnd();
    timeline.style.setProperty('--composer-height', cardHeight + 'px');
    alignEnd();
  });
  observer.observe(composer, { box: 'border-box' });
  observer.observe(timeline, { box: 'border-box' });
  timeline.addEventListener('scroll', () => {
    // Browser scroll anchoring can emit a scroll during the same resize.
    if (width === timeline.clientWidth && height === timeline.clientHeight) rememberEnd();
  }, { passive: true, signal });
  timeline.addEventListener('load', alignEnd, { capture: true, signal });
  signal.addEventListener('abort', () => observer.disconnect(), { once: true });
}

// Interaction controller migrated from the frozen Demo and the existing API integration.
// Vue owns the compiled page shell; this controller preserves its DOM interactions.
// Keep markup/classes aligned with prototype/demo-user/index.html.
export function mountUserInterface() {
  const lifecycle = new AbortController();
  const timers = new Set();
  const setTimeout = (callback, delay) => {
    const id = window.setTimeout(() => { timers.delete(id); if (!lifecycle.signal.aborted) callback(); }, delay);
    timers.add(id);
    return id;
  };
  const clearTimeout = (id) => { window.clearTimeout(id); timers.delete(id); };
  const fetch = (url, options = {}) => window.fetch(url, { ...options, signal: lifecycle.signal });
  const listenDocument = (type, listener) => document.addEventListener(type, listener, { signal: lifecycle.signal });

const demoArtworks = [
      {
        image: 'assets/inspiration/portrait-01.webp', title: '秋日庭院里的清丽少女', author: '即梦创作者', source: '即梦AI公开灵感', likes: 283, model: '图片 4.7', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `高清真人写真全身照，中景拍摄，容颜清丽脱俗，19岁清秀少女，日系清新风，浅米色、木色与绿色为主的配色，柔和自然光，冷白皮的年轻长发女子，杏色单肩系带长裙，户外平台旁有翠绿植物，背景是带卷帘的田园风房间，静谧雅致，画面清晰细腻，8K分辨率，专业摄影光源，全画幅清晰对焦。`
      },
      {
        image: 'assets/inspiration/portrait-02.webp', title: '深蓝礼服的优雅肖像', author: '即梦创作者', source: '即梦AI公开灵感', likes: 134, model: '图片 5.0 Lite', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `真人写真，64K高清，绝色美人，气质美女，肤白细腻光滑，盘发微乱蓬松，深蓝色紧身衣服，微笑，中色模糊背景，高级项链耳环，唯美，迷人，注视着镜头浅笑`
      },
      {
        image: 'assets/inspiration/portrait-03.webp', title: '秋日巷弄的随性抓拍', author: '即梦创作者', source: '即梦AI公开灵感', likes: 218, model: '图片 4.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `日常生活快照，非常规视角构图，随手一拍。年轻女性，娇柔可爱，气质出众，眼神灵动俏皮，冷白皮通透细腻，清新淡妆。强烈阳光倾洒在头发与脸上，风吹发丝飘动，光影斑驳，边缘发光，高饱和强对比，胶片颗粒。深棕长发微卷披散，浅蓝开衫外套、白色内搭吊带，秋日巷弄石阶旁，落叶轻旋，自然光线明亮柔和，高质量人像摄影，全画幅高清。`
      },
      {
        image: 'assets/inspiration/portrait-04.webp', title: '莫兰迪蓝调电影人像', author: '即梦创作者', source: '即梦AI公开灵感', likes: 196, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `绝色美人，气质美女，肤白细腻光滑，盘发微乱蓬松，深蓝色衣服，高级项链耳环，唯美迷人，注视镜头。电影级面光，光线追踪，冷白皮漫感质感，人物有最好的骨相，莫兰迪配色，高颜值网红，INS风，侧光，发丝轻飘，慵懒俏皮，东方美女，甜美氛围，构图优美，绝美角度拍摄。`
      },
      {
        image: 'assets/inspiration/portrait-05.webp', title: '深蓝圆领的东方少女', author: '即梦创作者', source: '即梦AI公开灵感', likes: 174, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `真人写真，64K高清，绝色美人，气质美女，肤白细腻光滑，盘发，深蓝色圆领衣服，高级项链耳环，唯美迷人，全身照，注视镜头。电影级面光，光线追踪，莫兰迪配色，INS风，侧光，发丝轻飘，甜美少女系，东方美女，冷白皮，偶像气质，皮肤美白透亮，构图优美。`
      },
      {
        image: 'assets/inspiration/portrait-06.webp', title: '暖棕影棚韩系写真', author: '即梦创作者', source: '即梦AI公开灵感', likes: 242, model: '图片 4.0', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `韩系氛围照片，20岁左右网红美女，妆容精致，搭配精致项链和耳环，黑色露肩上衣，背景为暖棕色低饱和磨砂质感墙面，正面柔光打光，人物面部柔和阴影过渡，摄影棚网红照质感，双手抱臂歪头，可爱笑眯眯表情，眼神灵动，胶片风格，明显颗粒感，柔光暖调。`
      },
      {
        image: 'assets/inspiration/portrait-07.webp', title: '法式窗边旗袍侧影', author: '即梦创作者', source: '即梦AI公开灵感', likes: 307, model: '图片 4.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `8K Ultra HD超高清人物写真，绝美东方女性，鹅蛋脸，黑长直秀发自然垂落，背身侧立在白色法式竖框落地窗旁，面部侧转45度，神态清冷慵懒；身穿浅杏色修身旗袍，豆沙粉与浅绿晕染花卉印花。自然光从右侧斜射，发丝边缘有细腻轮廓光，浅景深，背景自然虚化，真实皮肤肌理，低饱和暖调，写实摄影风格。`
      },
      {
        image: 'assets/inspiration/portrait-08.webp', title: '薄荷绿春日花束少女', author: '即梦创作者', source: '即梦AI公开灵感', likes: 225, model: '图片 4.0', ratio: '2:3', resolution: '1600 × 2400',
        prompt: `清甜治愈的春日氛围，19岁甜美少女，冷白皮，妆容清透，暖棕色侧编辫子。白色打底衫搭配薄荷绿色V领针织开衫，米白色蕾丝蛋糕长裙，怀抱透明玻璃纸包裹的小束鲜花，站在春日都市街道边，身后明黄色围墙与嫩绿树叶形成色彩对比，暖融融的自然光，写实摄影，画面明亮温柔。`
      },
      {
        image: 'assets/inspiration/photography-01.webp', title: '云雾草原的落日溪流', author: '即梦创作者', source: '即梦AI公开灵感', likes: 183, model: '图片 4.0', ratio: '9:16', resolution: '608 × 1080',
        prompt: `远山云雾缭绕，碧绿草原一望无际，清澈溪流潺潺流淌，蓝天白云温柔治愈，落日霞光温柔绚烂，森林清新通透，光影柔和唯美，大自然原生态美景，高清细腻，氛围感拉满，极致治愈，超广角风景大片`
      },
      {
        image: 'assets/inspiration/photography-02.webp', title: '黄金时刻的宏伟山脉', author: '即梦创作者', source: '即梦AI公开灵感', likes: 226, model: '图片 5.0 Lite', ratio: '2:3', resolution: '720 × 1080',
        prompt: `大师级风光摄影，真实摄影质感，高分辨率，自然光线。宏伟山脉高高耸起，前景有野花，黄金时刻的暖光，大气透视自然，层次丰富。三分法构图，12mm广角镜头，极致纵深感与透视，画面通透，色彩真实，保留自然纹理与轻微胶片颗粒。`
      },
      {
        image: 'assets/inspiration/photography-03.webp', title: '炊烟村庄的金色霞光', author: '即梦创作者', source: '即梦AI公开灵感', likes: 241, model: '图片 3.0', ratio: '9:16', resolution: '608 × 1080',
        prompt: `超高清8K画质，大师级风光摄影，电影级柔和光影质感，超广角远景构图，夕阳西下暖金色落日霞光铺满整片天空，连绵翠绿山林间静谧小村庄错落分布，屋顶升起缕缕炊烟，氛围温柔治愈，柔和逆光，自然写实色彩。`
      },
      {
        image: 'assets/inspiration/photography-04.webp', title: '蓝天草原的治愈远景', author: '即梦创作者', source: '即梦AI公开灵感', likes: 198, model: '图片 5.0 Pro', ratio: '9:16', resolution: '608 × 1080',
        prompt: `风景摄影，治愈心灵，蓝天，白云，森林，草原，溪流，远景，阳光，丁达尔效应，高速摄影，佳能 EOS R5，壁纸，高细节，8K，电影感自然光。`
      },
      {
        image: 'assets/inspiration/photography-05.webp', title: '乌兰布统的秋日晨光', author: '即梦创作者', source: '即梦AI公开灵感', likes: 174, model: '图片 5.0 Lite', ratio: '9:16', resolution: '608 × 1080',
        prompt: `单反风光摄影，广角镜头，远景，清晨，秋日的乌兰布统五彩滩，零星白桦树点缀画面，小河穿过薄雾缭绕的草原，羊群与骏马，朝阳刚刚露出地平线，超现实主义美景，8K超高清，高饱和度。`
      },
      {
        image: 'assets/inspiration/photography-06.webp', title: '蓝天青山的山野电影感', author: '即梦创作者', source: '即梦AI公开灵感', likes: 212, model: '图片 5.0 Lite', ratio: '9:16', resolution: '608 × 1080',
        prompt: `治愈山野风景，蓝天白云，青山连绵，自然氛围感拉满，超清画质，电影滤镜，柔和光影，简约高级，无杂质画面，意境感十足。`
      },
      {
        image: 'assets/inspiration/photography-07.webp', title: '冰岛悬崖与飞鸟', author: '即梦创作者', source: '即梦AI公开灵感', likes: 268, model: '图片 4.5', ratio: '3:4', resolution: '810 × 1080',
        prompt: `航拍视角，鲜绿色草坡上一个黑色人影，黄色小花点缀，右侧深色陡峭悬崖，左侧深色水面数百只白色海鸥飞舞。冰岛海边悬崖，清晨晴朗，阳光斜射草坡，氛围空灵孤寂，航拍写实摄影风格，暗色调与绿色草坡形成强烈对比，8K分辨率，DJI Mavic 3 Pro Cine航拍。`
      },
      {
        image: 'assets/inspiration/photography-08.webp', title: '雪山湖泊的橙色倒影', author: '即梦创作者', source: '即梦AI公开灵感', likes: 253, model: '图片 5.0 Lite', ratio: '9:16', resolution: '608 × 1080',
        prompt: `8K超清自然风光照片，写实风格，画面中央为壮丽雪山，前景是平静湖泊，湖面倒映雪山，夕阳照射下雪山呈现温暖橙色，云朵也被染成橙色，整体配色蓝色、橙色和白色，宁静而壮丽，细节精致，光影逼真。`
      },
      {
        image: 'assets/inspiration/photography-09.webp', title: '墨绿色山居意境海报', author: '即梦创作者', source: '即梦AI公开灵感', likes: 191, model: '图片 4.0', ratio: '3:4', resolution: '810 × 1080',
        prompt: `翠绿山峦主题的意境海报，葱郁绿色山坡覆盖草皮与苔藓，云雾笼罩山脊，画面下方偏右是一栋实木色小木屋。整体设计偏文艺与极简风格，墨绿色低饱和色调，保留中英文字混排与留白，传达心灵栖息在山间的宁静意境。`
      },
      {
        image: 'assets/inspiration/photography-10.webp', title: '国家地理感的远方', author: '即梦创作者', source: '即梦AI公开灵感', likes: 165, model: '图片 3.1', ratio: '2:3', resolution: '720 × 1080',
        prompt: `氛围感风景，胶片感，大师摄影作品，国家地理摄影风格，人物占十分之一画面，远景构图，真实自然光，细腻层次与故事感。`
      },
      {
        image: 'assets/inspiration/portrait-09.webp', title: '红衣流苏的中式美人', author: '即梦创作者', source: '即梦AI公开灵感', likes: 286, model: '图片 4.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `中式风格摄影，镜头特写，暖色调，冷白皮东方美女，极繁超长精致流苏头链，红色奢华异域服饰绣有复杂纹路，手持华丽工艺扇，中国传统大师级配色，银色点缀，神秘深邃，宁静与热烈并存，故事感与场景感。`
      },
      {
        image: 'assets/inspiration/portrait-10.webp', title: '暗黑蕾丝大家闺秀', author: '即梦创作者', source: '即梦AI公开灵感', likes: 232, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `大家闺秀真人写真，冷白皮，元气妆，亭亭玉立，高雅气质，柔和灯光，黑色长发编发，黑花发饰，黑色纱制衣服，蕾丝、蝴蝶结、绫罗绸缎与水晶首饰，暗黑甜美系，半身镜头，自然光线，高细节摄影。`
      },
      {
        image: 'assets/inspiration/portrait-11.webp', title: '江景旁的生活感肖像', author: '即梦创作者', source: '即梦AI公开灵感', likes: 208, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `人像摄影，冷白皮美女，瓜子脸，柔顺长发垂落肩头，修身高领长袖针织衫，身体微微前倾，表情自然害羞。江景自然色调与深色服装相互映衬，日常快照风格，近景写实，自然光影，生活气息，32K超高清细节。`
      },
      {
        image: 'assets/inspiration/portrait-12.webp', title: '迷雾山水中的蓝衣女性', author: '即梦创作者', source: '即梦AI公开灵感', likes: 274, model: '图片 4.0', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `电影级大片，25岁亚洲美女，清纯瓜子脸，冰瓷玉肌冷白皮，深蓝色休闲针织衫。背景为迷雾山水、冷蓝天空与飘动的深蓝围巾，人物表情从容坚定，复古文艺、大气磅礴，胶片颗粒，风吹发丝的动态。`
      },
      {
        image: 'assets/inspiration/anime-01.webp', title: '蓝发洛丽塔萌系少女', author: '即梦创作者', source: '即梦AI公开灵感', likes: 318, model: '图片 3.1', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `日式萌系动漫插画，蓝灰双马尾少女，蓝色眼眸清亮有高光，洛丽塔服饰，蝴蝶结、花朵、爱心等精致饰品，正面特写构图，手指摆出可爱姿势，浅蓝与白色主色调，清新治愈，细节丰富。`
      },
      {
        image: 'assets/inspiration/anime-02.webp', title: '高冷少女的3D厚涂肖像', author: '即梦创作者', source: '即梦AI公开灵感', likes: 263, model: '图片 3.0', ratio: '9:16', resolution: '936 × 1664',
        prompt: `3D动漫厚涂风格，丙烯颜料质感，18岁高冷少女，深棕色单边麻花辫与空气刘海，精致清冷五官，斜挎白色针织大单肩包，柔焦、华丽通透光影，32K超高清，OC渲染，细腻发丝与肌理。`
      },
      {
        image: 'assets/inspiration/anime-03.webp', title: '银白古风仙侠少年', author: '即梦创作者', source: '即梦AI公开灵感', likes: 291, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `CG建模，古风美少年，面部特写，冷白皮肤，凤眼清冷，灰色发丝凌乱拂面，华丽银饰从发间垂落，银白服装领口袖口精致华丽，高级朦胧梦幻氛围，写实国漫质感。`
      },
      {
        image: 'assets/inspiration/anime-04.webp', title: '樱花校园的治愈少年', author: '即梦创作者', source: '即梦AI公开灵感', likes: 245, model: '图片 4.5', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `动漫风格精致厚涂，少年感亚洲面孔，黑色头发，宽松高中校服外套，樱花校园与蓝天白云，自然柔光，强烈而温暖的光影对比，半厚涂CG渲染，线条流畅，治愈系高级插画。`
      },
      {
        image: 'assets/inspiration/anime-05.webp', title: '白泽相伴的国漫少女', author: '即梦创作者', source: '即梦AI公开灵感', likes: 337, model: '图片 3.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `3D国漫仙侠风格，栗色双马尾少女，发间插野花与羽毛，琥珀色杏眼，浅棕渐变草绿劲装，绣山海异兽与草木纹样，身侧跟随白泽幼兽，翠绿色自然粒子灵光，虚幻引擎电影级渲染。`
      },
      {
        image: 'assets/inspiration/anime-06.webp', title: '窗边热奶茶的治愈女性', author: '即梦创作者', source: '即梦AI公开灵感', likes: 224, model: '图片 5.0 Lite', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `现代2D漫剧风格，日系治愈动画质感，24岁温柔女性，奶茶棕羊毛卷，中长发齐刘海，米白针织毛衣与浅咖围巾，手捧热奶茶，暖调窗边逆光，赛璐璐平涂，低饱和暖色，单人半身立绘。`
      },
      {
        image: 'assets/inspiration/anime-07.webp', title: '深紫发少女的朦胧情绪', author: '即梦创作者', source: '即梦AI公开灵感', likes: 278, model: '图片 4.5', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `灵动纯美的深紫发少女，动态发丝凌乱飘动，泛光、柔焦、颗粒质感与伦勃朗光，高饱和反射折射，情绪写意，前卫视觉艺术与电影美学，CGI虚幻引擎5渲染，高级大片感。`
      },
      {
        image: 'assets/inspiration/anime-08.webp', title: '银发围巾的清冷特写', author: '即梦创作者', source: '即梦AI公开灵感', likes: 306, model: '图片 5.0 Lite', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `3D动漫风格，浅银长发女性面部特写，眼尾淡粉，温柔湿润的眼眸略带忧郁，纤细手指轻拉浅雾灰针织围巾半遮脸颊，冷灰银白基底，柔和朦胧光影，清冷又温柔，细腻治愈。`
      },
      {
        image: 'assets/inspiration/illustration-01.webp', title: '杭州地标凹版线稿海报', author: '即梦创作者', source: '即梦AI公开灵感', likes: 194, model: '图片 4.5', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `杭州现代地标建筑凹版印刷线稿，粗细线结合并保留铜版雕刻痕迹，橙白色调，西湖、三潭印月、灵隐寺、莲花体育场与江南山水，以清明上河图散点透视构图，大师级插画与现代海报排版。`
      },
      {
        image: 'assets/inspiration/illustration-02.webp', title: '山楂山药的新中式图形', author: '即梦创作者', source: '即梦AI公开灵感', likes: 167, model: '图片 4.0', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `新中式扁平渐变插画，以山楂和山药为主体，高度概括的图形，噪点肌理与色彩颗粒，纯白背景，多巴胺配色，红色与浅棕色为主，弥散渐变，年轻现代，极简先锋图形设计。`
      },
      {
        image: 'assets/inspiration/illustration-03.webp', title: '海滨小镇的冰淇淋车', author: '即梦创作者', source: '即梦AI公开灵感', likes: 228, model: '图片 4.7', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `丝网印刷风格，颗粒肌理，超广角平视视角，淡蓝色海滨小镇冰淇淋车，车顶有大型冰淇淋装饰，车门口摆放绿植与桌椅，蓝白双色为主，纯扁平插画，简约构图，高饱和8K。`
      },
      {
        image: 'assets/inspiration/illustration-04.webp', title: '森林梦境的白发少年', author: '即梦创作者', source: '即梦AI公开灵感', likes: 213, model: '图片 3.1', ratio: '3:4', resolution: '1104 × 1472',
        prompt: `极繁治愈系插画，童趣涂鸦与意识流梦境，白色及腰长发、蓝色眼睛的小男孩在森林玩耍，大色块、颗粒肌理、抽象扁平表现，非对称有角度构图。`
      },
      {
        image: 'assets/inspiration/illustration-05.webp', title: '梦幻森林动物涂鸦', author: '即梦创作者', source: '即梦AI公开灵感', likes: 184, model: '图片 4.0', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `极繁治愈系插画，梦幻森林动物角色，大色块与颗粒质感，色彩鲜艳饱和，童趣涂鸦和意识流自由表达，纯色背景，角落点缀手写体小字，整体色调协调。`
      },
      {
        image: 'assets/inspiration/illustration-06.webp', title: '蓝色菜篮子的日系海报', author: '即梦创作者', source: '即梦AI公开灵感', likes: 156, model: '图片 4.0', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `极简日系平面海报，丝网印刷与大面积留白，抽象变形的高饱和蓝色菜篮子，篮中露出樱桃，白色背景，简洁线条，90年代复古美学。`
      },
      {
        image: 'assets/inspiration/illustration-07.webp', title: '我的阿勒泰三联长卷', author: '即梦创作者', source: '即梦AI公开灵感', likes: 251, model: '图片 3.1', ratio: '9:16', resolution: '936 × 1664',
        prompt: `“我的阿勒泰”连续性三联竖版长卷，绘本与水彩插画，绿色高原、雪山、森林、绵羊和帐篷，鸟瞰视角，大色块与颗粒肌理，中英文字错落排版，简约高级，文艺留白，意识流叙事。`
      },
      {
        image: 'assets/inspiration/illustration-08.webp', title: '复古水彩的疯孩子', author: '即梦创作者', source: '即梦AI公开灵感', likes: 203, model: '图片 3.1', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `一群充满活力的孩子，厚重色彩与复古水彩质感，超级简约手绘图，美漫风格，局部英文排版，极致细节，鲜明艺术感染力。`
      },
      {
        image: 'assets/inspiration/illustration-09.webp', title: '神话山河的国风长卷', author: '即梦创作者', source: '即梦AI公开灵感', likes: 327, model: '图片 4.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `这些极繁主义的矢量图展现出独特的艺术魅力，它们以复杂的设计风格传达出丰富的情感。通过复杂的线条、形状和色彩，勾勒出国风插画，中式美学，中国神话故事场景与现代风相融合，体现出一种现代、时尚的美感，细节丰富，电影质感。`
      },
      {
        image: 'assets/inspiration/illustration-10.webp', title: '白金牡丹凹版海报', author: '即梦创作者', source: '即梦AI公开灵感', likes: 284, model: '图片 4.5', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `视觉海报，凹版印刷，白金图片，金色，抽象变形牡丹，牡丹5-6朵。精致的线条细致线条刻画细节，白金关系，以点线表现明暗关系，大师级排线，细致的细节，高清画质。白色背景，大片美学，大师杰作，极具视觉冲击力，获奖作品，大师级配色，大师级排版，高细节，高级感。布局协调。`
      },
      {
        image: 'assets/inspiration/illustration-11.webp', title: '云南地标古今图鉴', author: '即梦创作者', source: '即梦AI公开灵感', likes: 301, model: '图片 4.5', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `中国现代地标建筑凹版印刷线稿，0.8mm粗线勾勒外轮廓，0.2mm细线刻画细节，保留铜版雕刻痕迹，橙白色调，大师级排版，大标题“YUNNAN DESIGN ANCIENT”，极具艺术的现代海报版式设计。主体是中国现代地标建筑：云南勐焕大金塔，金马碧鸡坊，崇圣寺三塔，兴盛大桥，大理文庙，玉龙雪山，搭配山水，树木，孔雀，大象，绿植，采用清明上河图散点透视法构图。大师级别插画，高定风插画，画面丰富饱满，充满艺术性。`
      },
      {
        image: 'assets/inspiration/design-01.webp', title: '山河无恙水墨字体', author: '即梦创作者', source: '即梦AI公开灵感', likes: 176, model: '图片 3.0', ratio: '3:2', resolution: '1080 × 720',
        prompt: `文艺手写字体“山河无恙”，搭配英文小字“DESIGN BY BEIYU”，毛笔手写风格，水墨笔刷效果，笔画巧妙延长变形，黑底白字，视觉震撼的艺术字体设计。`
      },
      {
        image: 'assets/inspiration/design-02.webp', title: '霓虹线框实验字体海报', author: '即梦创作者', source: '即梦AI公开灵感', likes: 296, model: '图片 4.0', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `瑞士平面设计风格，纯黑背景，巨型交织立体无衬线英文大字，细密渐变线条构成半透明霓虹蓝紫线框，多层错位穿插，赛博透光质感，细小白字分布于空隙，高级暗黑实验字体海报。`
      },
      {
        image: 'assets/inspiration/design-03.webp', title: '行为艺术解构字体', author: '即梦创作者', source: '即梦AI公开灵感', likes: 162, model: '图片 4.1', ratio: '3:2', resolution: '1080 × 720',
        prompt: `设计“行为艺术”四个汉字，下方配英文“Performance art”，解构主义字体，笔画不规则切割与错位，线条几何化，日式极简排版，充足留白，高对比黑白，扁平矢量图形。`
      },
      {
        image: 'assets/inspiration/design-04.webp', title: '自由设计师街头字体', author: '即梦创作者', source: '即梦AI公开灵感', likes: 217, model: '图片 4.6', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `天蓝背景与黑色创意字体“自由设计师”，搭配“电商美工设计”和英文“Design”，夸张笔画弧度，街头涂鸦风格，尖锐边缘与流畅曲线，黄色线条和星星点缀，居中排版。`
      },
      {
        image: 'assets/inspiration/design-05.webp', title: '流体能量状态视觉系统', author: '即梦创作者', source: '即梦AI公开灵感', likes: 244, model: '图片 4.0', ratio: '3:4', resolution: '1728 × 2304',
        prompt: `视觉实验风格，“emi”形状的能量状态图标，以抽象流体、光和能量变化表达stillness、flow、surge，深色背景，现代数字艺术，实验性强但整体克制高级，非UI、非品牌logo。`
      },
      {
        image: 'assets/inspiration/design-06.webp', title: '奇易居士极繁封面', author: '即梦创作者', source: '即梦AI公开灵感', likes: 231, model: '图片 4.1', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `极繁主义矢量封面，复杂线条、形状和色彩勾勒“奇易居士”汉字场景，传统元素与现代风融合，下方排版中文标题与拼音，现代时尚、视觉盛宴、大师级封面设计。`
      },
      {
        image: 'assets/inspiration/design-07.webp', title: '心境篆刻极简标志', author: '即梦创作者', source: '即梦AI公开灵感', likes: 188, model: '图片 4.5', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `简约现代logo设计，浅米色背景，艺术化中文篆书篆刻字体“心境”，中间竖排小字拼音“XINJING”，文字居中构图，四周大量留白，富有文化内涵与艺术氛围。`
      },
      {
        image: 'assets/inspiration/design-08.webp', title: '绿色包装设计字体', author: '即梦创作者', source: '即梦AI公开灵感', likes: 209, model: '图片 4.0', ratio: '1:1', resolution: '1080 × 1080',
        prompt: `绿色背景与黑色创意字体“自由设计师”，搭配“包装设计”和英文“Design”，夸张笔画、街头涂鸦风格，尖锐边缘与流畅曲线，黄色线条和星星点缀，简约而有视觉冲击力。`
      },
      {
        image: 'assets/inspiration/design-09.webp', title: '内在光辉年度视觉', author: '即梦创作者', source: '即梦AI公开灵感', likes: 276, model: '图片 3.0', ratio: '3:4', resolution: '1104 × 1472',
        prompt: `风格：内在光辉，精神肖像，高级质感，大师级设计，强烈的光影效果，电影质感，国际流行色，抽象艺术，时尚风格，意识流风格，近景，神秘感。大师级排版，右下角半透明极小小字水印“ONE FLAIR DESIGN 2026”装饰性文字。`
      },
      {
        image: 'assets/inspiration/design-10.webp', title: '粒子古风品牌主视觉', author: '即梦创作者', source: '即梦AI公开灵感', likes: 319, model: '图片 4.7', ratio: '9:16', resolution: '1350 × 2400',
        prompt: `品牌设计，大师作品，国际化风格，精致排版，简约高级，纯藏青色背景，以碧蓝色背景为主色调平面图，沉稳高级，白色与碧蓝色渐变粒子线条形成古风人物，缩小，占画面1/3。显体态线条，抽象，营造轻奢、精致质感，强调稳定与聚焦，风格偏向商业美学，简约圆润、流畅对称、精致禅意、高级质感，银灰光泽，整体极简对称。空气感，设计感，没有文字，没有数字，没有英文。`
      },
      {
        image: 'assets/inspiration/design-11.webp', title: '燕归荷间轻奢标志', author: '即梦创作者', source: '即梦AI公开灵感', likes: 292, model: '图片 5.0 Pro', ratio: '9:16', resolution: '768 × 1366',
        prompt: `品牌设计，大师作品，国际化风格，精致排版，简约高级，纯藏青色背景，以碧蓝色背景为主色调平面图，沉稳高级，白色与碧蓝色渐变粒子线条形成燕子，内含荷叶与半开花蕾，整体标志占画面高度三分之一。体态线条抽象，营造轻奢、精致质感，强调稳定与聚焦，简约圆润、流畅对称、精致禅意、高级质感，银灰光泽，空气感与设计感。`
      }
    ];

    let artworks = [];
    const authStorageKey = 'dream-space-user-token';
    let sessionsStorageKey = '';
    const initialAuthToken = (() => { try { return localStorage.getItem(authStorageKey) || ''; } catch (error) { return ''; } })();
    const initialToday = (() => { const date = new Date(); return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`; })();
    const state = { page: 'inspiration', previousPage: 'inspiration', query: '', selected: 0, loggedIn: Boolean(initialAuthToken), authToken: initialAuthToken, userId: null, pendingIntent: null, currentSessionId: null, creditsRemaining: 80, creditsTotal: 100, authMode: 'login', generationFilters: { query: '', time: 'all', timeFrom: '', timeTo: '', mode: 'all', operation: 'all' }, draft: newGenerationDraft() };
    const pages = { inspiration: document.getElementById('inspirationPage'), detail: document.getElementById('detailPage'), generate: document.getElementById('generatePage'), profile: document.getElementById('profilePage'), recharge: document.getElementById('rechargePage'), redeem: document.getElementById('redeemPage'), billing: document.getElementById('billingPage'), author: document.getElementById('authorPage'), login: document.getElementById('loginPage') };
    const protectedRoutes = new Set(['generate', 'profile', 'recharge', 'redeem', 'billing']);
    let personalHome, publicAuthor, currentAuthorId = null, sessionIdentityReady = Promise.resolve();
    let detailArtworks = [], detailReturnAuthor = null;
    const toast = document.getElementById('toast');
    const sessionTimelines = new Map();
    const serverTasks = new Map();
    let historyReady = false;
    const taskPolls = new Map();
    const assetUrls = new Map();
    const assetTypes = new Map();
    let inspirationFeed = [];

    async function socialRequest(url, options = {}) {
      if (!state.loggedIn || !state.authToken) { route('login', { skipAuth: true }); throw new UiError("errors.signInRequired"); }
      const response = await fetch(url, { ...options, cache: 'no-store', headers: { ...(options.headers || {}), Authorization: `Bearer ${state.authToken}` } });
      if (response.status === 401) { state.pendingIntent = { type: 'route', page: state.page }; void validateStoredSession(); route('login', { skipAuth: true }); throw new UiError("errors.sessionExpired"); }
      if (!response.ok) { const body = await response.json().catch(() => null); throw apiError(body, "errors.operationFailed"); }
      return response.json();
    }

    function renderSocialStatus(status) {
      if (!status) return;
      bindText(document.getElementById('likeCount'), () => Number(status.likeCount ?? 0).toLocaleString(getLocale()));
      bindText(document.getElementById('favoriteCount'), () => Number(status.favoriteCount ?? 0).toLocaleString(getLocale()));
      document.getElementById('likeButton').setAttribute('aria-pressed', String(Boolean(status.liked)));
      document.getElementById('favoriteButton').setAttribute('aria-pressed', String(Boolean(status.favorited)));
      bindAttr(document.getElementById('likeButton'), 'aria-label', () => status.liked ? t("social.unlike") : t("social.like"));
      bindAttr(document.getElementById('favoriteButton'), 'aria-label', () => status.favorited ? t("social.unfavorite") : t("social.favorite"));
    }

    async function loadDetailSocial(item) {
      renderSocialStatus({ likeCount: item.likeCount, favoriteCount: item.favoriteCount, liked: false, favorited: false });
      const follow = document.getElementById('detailFollow');
      follow.classList.toggle('hidden', !item.authorId || item.authorId === state.userId);
      if (!state.loggedIn || !item.id) return;
      try {
        const [status, followStatus] = await Promise.all([socialRequest(`/api/user/social/inspirations/${item.id}`), item.authorId ? socialRequest(`/api/user/social/authors/${item.authorId}`) : null]);
        if (detailArtworks[state.selected] !== item) return;
        renderSocialStatus(status); if (followStatus) renderFollowButton(follow, followStatus.following);
      } catch (error) { if (detailArtworks[state.selected] === item && error.messageKey !== 'errors.signInRequired') showToast(() => errorText(error)); }
    }

    function renderFollowButton(button, following) {
      button.setAttribute('aria-pressed', String(Boolean(following))); bindText(button.querySelector('span'), () => following ? t("social.following") : t("social.follow")); button.querySelector('svg')?.setAttribute('data-lucide', following ? 'user-minus' : 'user-plus'); if (window.lucide) lucide.createIcons();
    }

    async function loadInspirationFeed() {
      try {
        const response = await fetch('/api/user/inspirations', { cache: 'no-store' });
        if (!response.ok) throw new UiError("errors.inspirationLoad");
        const items = await response.json();
        if (!Array.isArray(items)) throw new UiError("errors.inspirationData");
        artworks = items.map(item => publicInspiration(item));
        shuffleInspirationFeed();
        renderMasonry();
      } catch {
        artworks = [];
        inspirationFeed = [];
        renderMasonry();
        showToast(() => t("errors.inspirationUnavailable"));
      }
    }

    function shuffleInspirationFeed() {
      const previousFirst = inspirationFeed[0];
      inspirationFeed = [...artworks];
      for (let index = inspirationFeed.length - 1; index > 0; index -= 1) {
        const randomIndex = Math.floor(Math.random() * (index + 1));
        [inspirationFeed[index], inspirationFeed[randomIndex]] = [inspirationFeed[randomIndex], inspirationFeed[index]];
      }
      if (inspirationFeed.length > 1 && inspirationFeed[0] === previousFirst) {
        [inspirationFeed[0], inspirationFeed[1]] = [inspirationFeed[1], inspirationFeed[0]];
      }
    }

    function showToast(message) {
      bindText(toast, () => typeof message === 'function' ? message() : message);
      toast.classList.add('show');
      clearTimeout(showToast.timer);
      showToast.timer = setTimeout(() => toast.classList.remove('show'), 1800);
    }

    function formatCreditValue(value) {
      if (value >= 10000) return `${(value / 1000).toFixed(value >= 100000 ? 0 : 1).replace(/\.0$/, '')}K`;
      return String(value);
    }

    function updateQuota() {
      personalHome?.syncCredits();
      const display = document.getElementById('quotaDisplay');
      if (!display) return;
      const percent = Math.max(0, Math.min(100, (state.creditsRemaining / state.creditsTotal) * 100));
      const english = document.documentElement.lang === 'en';
      document.getElementById('quotaValue').textContent = `${formatCreditValue(state.creditsRemaining)} / ${formatCreditValue(state.creditsTotal)}`;
      bindText(document.getElementById('quotaLabel'), () => t("credits.title"));
      bindText(document.getElementById('quotaHint'), () => t("credits.cycleRemaining"));
      bindText(document.getElementById('quotaPercent'), () => t("credits.percentRemaining", {p0: Math.round(percent)}));
      const currentCost = generationOptionsLoaded ? pointsByResolution[priceTier(state.draft || {})] : null;
      bindText(document.getElementById('quotaCostHint'), () => currentCost ? (t("credits.perImage", {p0: currentCost})) : (t("generation.pricingUnavailable")));
      document.getElementById('quotaProgress').style.width = `${percent}%`;
      display.classList.toggle('is-low', percent <= 30 && percent > 10);
      display.classList.toggle('is-critical', percent <= 10);
      bindAttr(display, 'aria-label', () => t("credits.remaining", {p0: state.creditsRemaining, p1: state.creditsTotal}));
    }

    function syncAccountState() {
      const english = document.documentElement.lang === 'en';
      const action = document.getElementById('accountAction');
      action.querySelector('[data-account-icon], svg')?.remove();
      action.insertAdjacentHTML('afterbegin', `<i data-account-icon data-lucide="${state.loggedIn ? 'log-out' : 'log-in'}" aria-hidden="true"></i>`);
      bindText(document.getElementById('accountLabel'), () => state.loggedIn ? (t("auth.signOut")) : (t("auth.signIn")));
      document.getElementById('quotaDisplay').classList.toggle('hidden', !state.loggedIn);
      document.getElementById('profileMenuButton').classList.toggle('hidden', !state.loggedIn);
      document.getElementById('accountMenuButton').classList.toggle('logged-in', state.loggedIn);
      bindAttr(document.getElementById('accountMenuButton'), 'aria-label', () => state.loggedIn ? (t("account.settings")) : (t("common.settings")));
      try {
        if (state.authToken) localStorage.setItem(authStorageKey, state.authToken);
        else localStorage.removeItem(authStorageKey);
      } catch (error) { /* File previews may disable storage. */ }
      updateQuota();
      if (window.lucide) lucide.createIcons();
    }

    async function validateStoredSession() {
      if (!state.authToken) return false;
      const token = state.authToken;
      try {
        const response = await fetch('/api/user/auth/me', {
          headers: { Authorization: `Bearer ${state.authToken}` }
        });
        if (response.status !== 401 && response.status !== 403 && !response.ok) {
          showToast(() => t("errors.serviceSessionRetained"));
          return false;
        }
        if (!response.ok) throw new Error('Session expired');
        const session = await response.json();
        if (token !== state.authToken) return false;
        state.userId = session.userId;
        sessionsStorageKey = `dream-space-generation-sessions:${session.userId}`;
        state.creditsRemaining = session.creditsRemaining;
        state.creditsTotal = session.creditsTotal;
        updateQuota();
        return true;
      } catch (error) {
        if (token !== state.authToken) return false;
        // A restart or network outage is not evidence that the login expired.
        if (!(error instanceof Error) || error.message !== 'Session expired') {
          showToast(() => t("errors.networkSessionRetained"));
          return false;
        }
        clearGenerationHistory();
        state.authToken = '';
        state.userId = null;
        state.loggedIn = false;
        syncAccountState();
        if (protectedRoutes.has(state.page)) route('login', { skipAuth: true });
        return false;
      }
    }

    const searchHistoryStorageKey = 'dream-space-search-history';
    let searchHistory = (() => {
      try {
        const saved = JSON.parse(localStorage.getItem(searchHistoryStorageKey));
        return Array.isArray(saved) ? saved.filter(value => typeof value === 'string').slice(0, 8) : [];
      } catch (error) {
        return [];
      }
    })();

    function saveSearchHistory() {
      try { localStorage.setItem(searchHistoryStorageKey, JSON.stringify(searchHistory)); } catch (error) { /* File previews may disable storage. */ }
    }

    function renderSearchHistory() {
      const list = document.getElementById('searchHistoryList');
      list.replaceChildren();
      document.getElementById('searchHistoryClear').disabled = searchHistory.length === 0;
      if (!searchHistory.length) {
        const empty = document.createElement('span');
        empty.className = 'search-history-empty';
        bindText(empty, () => t("explore.noSearchHistory"));
        list.appendChild(empty);
        return;
      }
      searchHistory.forEach(value => {
        const chip = document.createElement('button');
        chip.className = 'search-history-chip';
        chip.type = 'button';
        chip.textContent = value;
        chip.title = value;
        chip.addEventListener('click', () => commitInspirationSearch(value));
        list.appendChild(chip);
      });
    }

    function commitInspirationSearch(value) {
      const query = value.trim();
      if (!query) return;
      state.query = query;
      document.getElementById('inspirationSearch').value = query;
      document.getElementById('searchClear').classList.remove('hidden');
      searchHistory = [query, ...searchHistory.filter(item => item !== query)].slice(0, 8);
      saveSearchHistory();
      renderSearchHistory();
      document.getElementById('searchHistoryPanel').classList.add('hidden');
      renderMasonry();
    }

    function route(page, options = {}) {
      if (protectedRoutes.has(page) && !state.loggedIn && !options.skipAuth) {
        state.pendingIntent = { type: 'route', page };
        state.previousPage = state.page;
        return route('login', { skipAuth: true });
      }
      if (state.page === 'detail' && page !== 'detail') {
        // Navigation must not silently turn a failed or pending reference into a text-only draft.
        if (page === 'generate' && previousDraft && (upload.busy || referenceImportRequest || upload.preview || state.draft.importFailed)) {
          showToast(() => t(upload.busy || referenceImportRequest ? 'generation.referenceUploadInProgress' : 'generation.refUploadFailed'));
          return;
        }
        closeQuickComposer(page === 'generate' || state.pendingIntent?.type === 'transfer');
      }
      if(state.page==='recharge'&&page!=='recharge')paymentUi.stopPolling();
      if (state.page === 'profile' && page !== 'profile') personalHome?.leave();
      if (state.page === 'author' && page !== 'author') publicAuthor?.leave();
      if (state.page === 'login' && page !== 'login' && state.authMode === 'register') setAuthMode('login');
      state.previousPage = state.page;
      state.page = page;
      document.getElementById('accountMenu').classList.add('hidden');
      document.getElementById('accountMenuButton').setAttribute('aria-expanded', 'false');
      picker.close();
      Object.entries(pages).forEach(([name, element]) => element.classList.toggle('hidden', name !== page));
      document.getElementById('primaryNav').classList.toggle('hidden', page === 'login');
      document.querySelectorAll('.nav-btn[data-route]').forEach(button => button.classList.toggle('active', button.dataset.route === page || (page === 'detail' && button.dataset.route === 'inspiration')));
      if (page === 'profile') { void personalHome?.enter(); }
      if (page === 'recharge') { void loadRechargePage(); }
      if (page === 'redeem') { resetRedeemPage(); }
      if (page === 'billing') { void loadBillingPage(); }
      if (page === 'author') {
        currentAuthorId = options.authorId || currentAuthorId;
        if (currentAuthorId) void publicAuthor?.enter(currentAuthorId, { focusWorkId: options.focusWorkId });
      }
      if (page === 'inspiration') {
        void loadInspirationFeed();
      }
      if (page === 'generate' && state.loggedIn) {
        // Entering the image-generation module always starts on a clean composer.
        // The persisted conversations remain in the sidebar and can be opened explicitly.
        renderNewConversationState();
        applyDraft();
        loadGenerationOptions();
      }
      const nextHash = page === 'author' ? `author/${currentAuthorId}` : page;
      if (location.hash !== `#${nextHash}`) window.location.hash = nextHash;
      window.scrollTo(0, 0);
    }

    function accountBack() { route(state.previousPage && !['recharge','redeem','billing','login'].includes(state.previousPage) ? state.previousPage : 'inspiration'); }
    const paymentUi=createPaymentUi({session:()=>state,refreshBalance:validateStoredSession,toast:showToast,route,escape:escapePublicText,signal:lifecycle.signal});
    async function loadRechargePage(){await paymentUi.page();}
    async function openRechargeRedeem(){if(!state.loggedIn)return route('login',{skipAuth:true});const backdrop=document.getElementById('rechargeRedeemBackdrop');backdrop.classList.remove('hidden');document.getElementById('accountMenu').classList.add('hidden');document.getElementById('rechargeTab').click();document.getElementById('rechargeRedeemClose').focus();await paymentUi.loadModal();}
    function closeRechargeRedeem(){document.getElementById('rechargeRedeemBackdrop').classList.add('hidden');document.getElementById('rechargeRedeemMenuButton').focus();}
    function switchRechargeRedeem(mode){const recharge=mode==='recharge';document.getElementById('rechargeTab').classList.toggle('active',recharge);document.getElementById('rechargeTab').setAttribute('aria-selected',String(recharge));document.getElementById('redeemTab').classList.toggle('active',!recharge);document.getElementById('redeemTab').setAttribute('aria-selected',String(!recharge));document.getElementById('rechargePanel').classList.toggle('hidden',!recharge);document.getElementById('redeemPanel').classList.toggle('hidden',recharge);if(!recharge)document.getElementById('redeemModalCode').focus();}
    function resetRedeemPage(){ const form=document.getElementById('redeemPageForm'); form.reset(); document.getElementById('redeemPageError').textContent=''; document.getElementById('redeemPageSuccess').classList.add('hidden'); }
    async function submitRedeemPage(event){ event.preventDefault(); const input=document.getElementById('redeemPageCode'),error=document.getElementById('redeemPageError'),button=document.getElementById('redeemPageSubmit'); const code=input.value.trim(); if(!code){bindText(error,()=>t("errors.codeRequired"));input.focus();return;} button.disabled=true; bindText(error, () => t("payment.redeeming")); try { const response=await fetch('/api/user/entitlements/redeem',{method:'POST',headers:{'Content-Type':'application/json',Authorization:`Bearer ${state.authToken}`},body:JSON.stringify({code})}); const result=await response.json().catch(()=>null); if(!response.ok)throw apiError(result, response.status===401?'errors.sessionExpiredPeriod':'errors.invalidRedemption'); await validateStoredSession(); error.textContent=''; bindText(document.getElementById('redeemPageSuccessCopy'), () => t("payment.redeemedPoints", {p0: Number(result?.points||0).toLocaleString(getLocale())})); document.getElementById('redeemPageSuccess').classList.remove('hidden'); } catch(e){bindText(error, () => e instanceof Error?errorText(e):t("errors.redemptionFailed"));} finally{button.disabled=false;} }
    async function loadBillingPage(){paymentUi.cancelBilling();document.querySelectorAll('[data-billing-tab]').forEach(button=>{const active=button.dataset.billingTab==='credits';button.classList.toggle('active',active);button.setAttribute('aria-selected',String(active));});await loadCreditBillingPage();}
    async function loadCreditBillingPage(){ const content=document.getElementById('billingPageContent'); content.innerHTML=`<p>${h("billing.loading")}</p>`; try { const response=await fetch('/api/user/credits/history/page?limit=30',{headers:{Authorization:`Bearer ${state.authToken}`},cache:'no-store'}); if(!response.ok)throw new UiError("errors.billingLoad"); const page=await response.json(); if(!document.querySelector('[data-billing-tab=credits]')?.classList.contains('active'))return; const labels={recharge:'billing.recharge',adjustment:'billing.adjustment',reserve:'billing.reserve',charge:'billing.charge',release:'billing.release',refund:'billing.refund',refund_hold:'billing.refundHold',refund_release:'billing.refundRelease',payment_refund:'billing.paymentRefund'}; content.innerHTML=`<div class="billing-table-wrap"><table class="credit-history-table"><thead><tr><th>${h("common.time")}</th><th>${h("common.type")}</th><th>${h("credits.unit")}</th><th>${h("billing.images")}</th><th>${h("billing.size")}</th><th>${h("billing.description")}</th></tr></thead><tbody>${page.items.length?page.items.map(item=>`<tr><td>${dateHtml(item.created_at)}</td><td>${labels[item.type]?h(labels[item.type]):escapePublicText(item.type)}</td><td>${['charge','reserve','refund_hold'].includes(item.type)?'−':['recharge','release','refund_release'].includes(item.type)?'+':''}${item.points}</td><td>${item.image_count?h("generation.imagesCount", {p0: item.image_count}):'—'}</td><td>${creditHistorySize(item)}</td><td class="credit-history-prompt">${ledgerDescription(item)}</td></tr>`).join(''):`<tr><td colspan="6" class="credit-history-empty">${h("billing.empty")}</td></tr>`}</tbody></table></div>`; } catch(error){content.innerHTML=`<p class="form-error">${errorHtml(error,"errors.billingRetry")}</p>`;} }

    async function openAuthorPage(authorId, options = {}) {
      if (state.authToken && !state.userId) await sessionIdentityReady;
      if (isOwnAuthor(authorId, state.userId)) { route('profile'); return; }
      route('author', { ...options, authorId });
    }

    function renderMasonry() {
      const grid = document.getElementById('masonry');
      const query = state.query.trim().toLowerCase();
      const english = document.documentElement.lang === 'en';
      const visible = inspirationFeed.filter(item => !query || `${item.title} ${item.author} ${item.prompt}`.toLowerCase().includes(query));
      grid.innerHTML = visible.map(item => {
        const index = artworks.indexOf(item), safe = escapePublicText;
        const author = safe(item.authorIsDefault ? t('profile.creator') : item.author);
        const size = safe(item.pixelSize || '—');
        return `<button class="art-card" type="button" data-art-index="${index}" aria-label="${t("explore.openArtwork")}：${author} · ${size}"><img src="${safe(item.image)}" alt="${author} · ${size}"><span class="art-overlay"><span class="art-meta"><span class="art-author">${author}</span><span class="art-size">${size}</span></span><span class="same-chip">${h("explore.recreate")}</span></span></button>`;
      }).join('');
      grid.querySelectorAll('img').forEach(image => {
        const updateSize = () => {
          const card = image.closest('.art-card');
          const artwork = artworks[Number(card?.dataset.artIndex)];
          if (!card || !artwork) return;
          artwork.pixelSize = pixelDimensions(image.naturalWidth, image.naturalHeight);
          const author = artwork.authorIsDefault ? t('profile.creator') : artwork.author;
          const label = `${author} · ${artwork.pixelSize}`;
          card.setAttribute('aria-label', `${t('explore.openArtwork')}：${label}`);
          image.alt = label;
          const size = card.querySelector('.art-size');
          if (size) size.textContent = artwork.pixelSize;
        };
        if (image.complete) updateSize(); else image.addEventListener('load', updateSize, { once: true });
        image.addEventListener('error', updateSize, { once: true });
      });
      document.getElementById('emptyState').classList.toggle('hidden', visible.length > 0);
      grid.classList.toggle('hidden', visible.length === 0);
      bindText(document.getElementById('emptyTitle'), () => t("explore.noResults"));
      bindText(document.getElementById('emptyCopy'), () => t("explore.noResultsHelp"));
      grid.querySelectorAll('[data-art-index]').forEach(card => card.addEventListener('click', () => openDetail(Number(card.dataset.artIndex), artworks, null)));
    }

    function closePublicDetail() {
      const item = detailArtworks[state.selected];
      if (detailReturnAuthor) void openAuthorPage(detailReturnAuthor, { focusWorkId: item?.id });
      else route('inspiration', { skipAuth: true });
    }

    function syncDetailPromptToggle() {
      const prompt = document.getElementById('detailPrompt'), toggle = document.getElementById('detailPromptToggle');
      if (!prompt || !toggle || document.getElementById('detailPage').classList.contains('hidden')) return;
      const overflowing = prompt.scrollHeight > prompt.clientHeight + 2;
      toggle.classList.toggle('hidden', !overflowing && prompt.classList.contains('prompt-text-collapsed'));
    }

    function openDetail(index, collection = detailArtworks, returnAuthor = detailReturnAuthor) {
      const item = collection[index];
      if (!item) return;
      detailArtworks = collection; detailReturnAuthor = returnAuthor; state.selected = index;
      closeQuickComposer(false);
      document.querySelector('.detail-panel').scrollTop = 0;
      const image = document.getElementById('detailImage');
      const renderFile = (width, height) => bindText(document.getElementById('detailFile'), () =>
        t('generation.fileInfo') + '   ' + fileDescription(width, height, item.contentType));
      renderFile(item.pixelWidth, item.pixelHeight);
      image.onload = () => renderFile(image.naturalWidth, image.naturalHeight);
      image.onerror = () => bindText(document.getElementById('detailFile'), () => t('errors.imageDisplay'));
      image.src = item.image;
      image.alt = item.title;
      bindText(document.getElementById('detailAuthor'),()=>item.authorIsDefault?t('profile.creator'):item.author);
      const avatar = document.getElementById('detailAvatar'); bindText(avatar, () => item.authorIsDefault?t('profile.creatorInitial'):[...item.author][0] || t("profile.creatorInitial"));
      if (item.authorAvatar) { const image = document.createElement('img'); image.src = item.authorAvatar; image.alt = ''; image.addEventListener('error', () => image.remove(), { once: true }); avatar.append(image); }
      const authorLink = document.getElementById('detailAuthorLink');
      authorLink.href = item.authorId ? `#author/${item.authorId}` : '#inspiration';
      bindAttr(authorLink, 'aria-label', () => t("profile.viewNamedAuthor", {p0: item.authorIsDefault?t('profile.creator'):item.author}));
      document.getElementById('detailTitle').textContent = item.title;
      bindText(document.getElementById('detailDate'), () => item.publishedAt ? (t("explore.publishedDate", {p0: new Date(item.publishedAt).toLocaleDateString(getLocale())})) : (t("explore.publicInspiration")));
      document.getElementById('detailPrompt').textContent = item.prompt;
      document.getElementById('detailPrompt').classList.add('prompt-text-collapsed');
      document.getElementById('detailPromptToggle').classList.add('hidden');
      document.getElementById('detailPromptToggle').setAttribute('aria-expanded', 'false');
      bindText(document.getElementById('detailPromptToggle'), () => t("generation.expandPrompt"));
      const chips = document.getElementById('detailSpecs');
      chips.replaceChildren();
      const type = document.createElement('strong');
      bindText(type, () => t('generation.imageGeneration'));
      chips.append(type);
      for (const key of Object.keys(workSettings(item))) {
        const chip = document.createElement('span');
        const label = document.createElement('span'), value = document.createElement('strong');
        bindText(label, () => t('generation.short.' + key));
        bindText(value, () => workSettings(item)[key]);
        chip.append(label, value);
        chips.append(chip);
      }
      void loadDetailSocial(item);
      document.getElementById('prevArtwork').disabled = index === 0;
      document.getElementById('nextArtwork').disabled = index === detailArtworks.length - 1;
      route('detail', { skipAuth: true });
      requestAnimationFrame(syncDetailPromptToggle);
    }

    // The same live composer moves between the studio and detail. It never submits from detail.
    let previousDraft = null;
    function closeQuickComposer(keepDraft) {
      if (!previousDraft) return;
      const composer = document.getElementById('generateComposer');
      document.querySelector('.generation-main').append(composer);
      composer.classList.remove('detail-composer');
      document.querySelector('.detail-layout').classList.remove('has-detail-composer');
      if (!keepDraft) {
        changeDraftContext();
        state.draft = previousDraft;
      }
      previousDraft = null;
      applyDraft();
    }

    function transferToGenerate(withReference) {
      const item = detailArtworks[state.selected];
      if (!item || submitting) return;
      if (upload.busy || referenceImportRequest || upload.preview) {
        showToast(() => t(upload.busy || referenceImportRequest ? 'generation.referenceUploadInProgress' : 'generation.refUploadFailed'));
        return;
      }
      changeDraftContext();
      previousDraft ??= state.draft;
      const { draft, missing } = draftFromWork(item, choices);
      state.draft = draft;
      if (withReference && !state.loggedIn) {
        state.pendingIntent = { type: 'transfer', withReference: true, referenceUrl: item.image, usedDefaults: missing.length > 0 };
        route('login', { skipAuth: true });
        return;
      }
      const composer = document.getElementById('generateComposer');
      document.getElementById('detailPage').append(composer);
      composer.classList.add('detail-composer');
      document.querySelector('.detail-layout').classList.add('has-detail-composer');
      applyDraft();
      document.getElementById('generatePrompt').focus({ preventScroll: true });
      if (state.loggedIn) void loadGenerationOptions();
      if (withReference) void importPublicReference(item.image);
      if (missing.length) showToast(() => t('generation.useDefaults'));
      else if (!withReference) showToast(() => t('generation.promptApplied'));
    }

    function submitDetailGeneration() {
      if (upload.busy || referenceImportRequest || upload.preview || state.draft.importFailed) return;
      persistCurrentSession();
      if (!state.loggedIn) {
        state.pendingIntent = { type: 'transfer', withReference: false };
        route('login', { skipAuth: true });
        return;
      }
      route('generate');
      document.getElementById('generatePrompt').focus();
    }

    async function downloadCurrentArtwork() {
      const item = detailArtworks[state.selected];
      const button = document.getElementById('downloadArtwork');
      if (!item || button.disabled) return;
      button.disabled = true;
      try {
        const response = await fetch(item.image, { cache: 'no-store' });
        if (!response.ok) throw new Error('Image unavailable');
        const blob = await response.blob();
        const mime = await imageMime(blob);
        const url = URL.createObjectURL(blob.slice(0, blob.size, mime));
        try { downloadWork(url, item.title || 'dream-' + item.id, mime); }
        finally { setTimeout(() => URL.revokeObjectURL(url), 30000); }
        showToast(() => t('generation.hdDownloadStarted'));
      } catch { showToast(() => t('generation.downloadError')); }
      finally { button.disabled = false; }
    }

    function downloadGeneratedImage(source) {
      const link = document.createElement('a');
      link.href = source;
      // A saved result may be selected again as a reference. Keep its actual format.
      const mime = assetTypes.get(source);
      const extension = mime === 'image/jpeg' ? 'jpg' : mime === 'image/webp' ? 'webp'
        : source?.startsWith('blob:') ? 'png' : 'webp';
      link.download = `dream-space-${Date.now()}.${extension}`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      showToast(() => t("generation.downloadStarted"));
    }

    let imagePreviewTrigger = null;

    function openImagePreview(source, alt, trigger = null) {
      const backdrop = document.getElementById('imagePreviewBackdrop');
      const image = document.getElementById('imagePreviewImage');
      imagePreviewTrigger = trigger || document.activeElement;
      image.src = source;
      image.alt = alt;
      document.getElementById('imagePreviewDownload').dataset.source = source;
      backdrop.classList.remove('hidden');
      document.body.classList.add('preview-open');
      document.getElementById('imagePreviewClose').focus();
    }

    function closeImagePreview() {
      document.getElementById('imagePreviewBackdrop').classList.add('hidden');
      document.getElementById('imagePreviewImage').removeAttribute('src');
      document.body.classList.remove('preview-open');
      imagePreviewTrigger?.focus?.();
      imagePreviewTrigger = null;
    }

    function localizedModelName(value) { return displayValue(value); }

    const referencePreviewUrls = new Map();
    const referencePreviewRequests = new Map();
    function renderReferenceStrip(strip, reference) {
      strip.replaceChildren();
      strip.classList.toggle('hidden', !reference);
      if (!reference) return;
      const item = document.createElement('div'); item.className = 'ref-item';
      const image = document.createElement('img');
      image.className = 'ref-thumb';
      image.alt = t('generation.addedReference');
      const remove = document.createElement('button');
      remove.className = 'ref-remove';
      remove.type = 'button';
      remove.dataset.removeReference = '';
      remove.setAttribute('aria-label', t('generation.removeReference'));
      remove.textContent = '×';
      item.append(image, remove);
      strip.append(item);
      function unavailable() {
        const warning = document.createElement('span');
        warning.className = 'ref-preview-error';
        warning.textContent = '!';
        warning.title = t('generation.refPreviewUnavailable');
        warning.setAttribute('aria-label', warning.title);
        image.replaceWith(warning);
      }
      image.onerror = unavailable;
      const cached = referencePreviewUrls.get(reference);
      if (cached || reference.startsWith('blob:')) { image.src = cached || reference; return; }
      if (!reference.startsWith('reference/')) return unavailable();
      const id = reference.slice('reference/'.length);
      if (!referencePreviewRequests.has(reference)) {
        const token = state.authToken;
        const pending = fetch('/api/user/generation/reference-images/' + encodeURIComponent(id), {
          headers: { Authorization: 'Bearer ' + token }
        }).then(response => {
          if (!response.ok) throw new Error('reference preview');
          return response.blob();
        }).then(blob => {
          if (state.authToken !== token || state.draft.reference !== reference || lifecycle.signal.aborted) return;
          const url = URL.createObjectURL(blob);
          referencePreviewUrls.set(reference, url);
          return url;
        }).finally(() => referencePreviewRequests.delete(reference));
        referencePreviewRequests.set(reference, pending);
      }
      referencePreviewRequests.get(reference).then(url => { if (url) image.src = url; }).catch(unavailable);
    }

    function disposePreview(reference) {
      if (referencePreviewUrls.has(reference)) URL.revokeObjectURL(referencePreviewUrls.get(reference));
      referencePreviewUrls.delete(reference);
    }

    function removeReferenceImage() {
      if (upload.preview) {
        upload.reset();
      } else {
        const removed = state.draft.reference;
        state.draft.reference = null;
        // Detaching a historical image only edits this draft, never its source task.
        if (removed?.startsWith('reference/') && !state.draft.sourceTaskId && !submitting) {
          const id = encodeURIComponent(removed.slice('reference/'.length));
          void fetch('/api/user/generation/reference-images/' + id, {
            method: 'DELETE', headers: { Authorization: 'Bearer ' + state.authToken }
          }).catch(() => {});
        }
        disposePreview(removed);
      }
      refreshReferences();
      document.getElementById('generatePrompt').focus();
      showToast(() => t('generation.referenceRemoved'));
    }

    function refreshReferences() {
      const reference = upload.preview || state.draft.reference;
      renderReferenceStrip(document.getElementById('generateRefStrip'), reference);
      updateComposerState();
      renderParameterOptions();
    }

    function applyDraft() {
      for (const key of referencePreviewUrls.keys()) if (key !== state.draft.reference) disposePreview(key);
      const prompt = document.getElementById('generatePrompt');
      if (prompt.value !== state.draft.prompt) prompt.value = state.draft.prompt;
      const privacyHint = document.getElementById('draftPrivacyHint');
      privacyHint.classList.toggle('hidden', !state.draft.privateContent);
      bindText(privacyHint, () => t("generation.inheritedPrivacy"));
      updatePromptLengthHint();
      refreshReferences();
      updateQuota();
    }

    const supported = { ratio: IMAGE_RATIOS, resolution: IMAGE_RESOLUTIONS, count: IMAGE_COUNTS,
      quality: IMAGE_QUALITIES, outputFormat: IMAGE_FORMATS };
    let choices = supported;
    let pointsByResolution = {};
    let pricingVersion = null;
    let generationOptionsRequest = null;
    let generationOptionsLoaded = false;
    let pricingFailed = false;
    let generationAvailable = false;
    let referenceImageAvailable = false;
    let referenceImportRequest = null;
    let draftContextVersion = 0;
    let submitting = false;
    observeComposerSpace(document.getElementById('timeline'), document.getElementById('generateComposer'), lifecycle.signal);
    const picker = mountGenerationPicker(document.getElementById('parameterBar'), (key, value) => {
      if (!choices[key].includes(value) || submitting) return;
      state.draft[key] = value;
      if (key === 'outputFormat') Object.assign(state.draft, normalizedSettings(state.draft));
      renderParameterOptions();
      updateQuota();
    }, lifecycle.signal);
    const upload = createReferenceUpload({
      session: () => state.authToken,
      canUpload: () => referenceImageAvailable && generationOptionsLoaded && !submitting,
      refresh: refreshReferences, notify: showToast,
      accept: (reference, url) => {
        disposePreview(state.draft.reference);
        referencePreviewUrls.set(reference, url);
        delete state.draft.importFailed;
        state.draft.reference = reference;
        refreshReferences();
      }
    });

    function changeDraftContext() {
      draftContextVersion++;
      picker.close();
      referenceImportRequest = null;
      if (upload.preview) {
        upload.reset();
        refreshReferences();
      }
    }

    function estimatedCostLabel() {
      if (!generationOptionsLoaded) return t(pricingFailed ? 'generation.pricingUnavailable' : 'generation.pricingLoading');
      const points = estimatedPoints(state.draft, pointsByResolution);
      return points === null ? t('generation.pricingUnavailable') : t('credits.estimate', {p0: points});
    }

    async function loadGenerationOptions() {
      if (!state.authToken) return false;
      if (generationOptionsRequest) return generationOptionsRequest;
      const token = state.authToken;
      generationOptionsRequest = (async () => {
        try {
          const response = await fetch('/api/user/generation/options', {
            headers: { Authorization: `Bearer ${token}` }, cache: 'no-store'
          });
          if (!response.ok) throw new UiError("errors.parametersLoad");
          const options = await response.json();
          if (token !== state.authToken) return false;
          const offered = { ratio: options.aspectRatios, resolution: options.resolutions,
            count: options.imageCounts, quality: options.qualities, outputFormat: options.outputFormats };
          const available = {};
          for (const [key, allowed] of Object.entries(supported)) {
            available[key] = allowed.filter(value => Array.isArray(offered[key]) && offered[key].includes(value));
            if (!available[key].length) throw new UiError('errors.invalidPricing');
          }
          if (!options.pricingVersion || !available.resolution.every(key =>
            Number.isInteger(options.pointsByResolution?.[key]) && options.pointsByResolution[key] > 0))
            throw new UiError('errors.invalidPricing');
          choices = available;
          pointsByResolution = options.pointsByResolution;
          generationAvailable = options.generationAvailable === true;
          referenceImageAvailable = options.referenceImageAvailable === true;
          pricingVersion = options.pricingVersion;
          generationOptionsLoaded = true;
          pricingFailed = false;
          for (const [key, allowed] of Object.entries(choices)) {
            if (!allowed.includes(state.draft[key])) {
              state.draft[key] = allowed[0];
              if (key === 'outputFormat') Object.assign(state.draft, normalizedSettings(state.draft));
              showToast(() => t('generation.useDefaults'));
            }
          }
          renderParameterOptions();
          updateQuota();
          return true;
        } catch (error) {
          if (token !== state.authToken) return false;
          generationOptionsLoaded = false;
          pricingFailed = true;
          referenceImageAvailable = false;
          renderParameterOptions();
          bindText(document.getElementById('quotaCostHint'), () => t("generation.pricingUnavailable"));
          showToast(() => t("errors.pricingLoad"));
          return false;
        }
      })();
      try { return await generationOptionsRequest; }
      finally { generationOptionsRequest = null; }
    }
    window.addEventListener('focus', () => { if (state.loggedIn && window.location.hash === '#generate') loadGenerationOptions(); }, {signal: lifecycle.signal});
    listenDocument('visibilitychange', () => { if (!document.hidden && state.loggedIn && window.location.hash === '#generate') loadGenerationOptions(); });

    function taskPromptMeta(task) {
      const points = task.reservedPoints;
      const spec = workSettings({ ...task, ...(task.hasImageParameters === false ? {} : task.imageParameters) });
      const quality = t('generation.short.quality') + ' ' + spec.quality;
      const format = t('generation.short.outputFormat') + ' ' + spec.outputFormat;
      const parts = [spec.ratio, spec.resolution, spec.count, quality, format];
      if (Number.isFinite(points)) parts.push(t('credits.estimate', { p0: points }));
      return parts.join(' · ');
    }

    function cssAspectRatio(value) {
      const match = String(value || '1:1').match(/^(\d+)\s*:\s*(\d+)$/);
      return match ? `${match[1]} / ${match[2]}` : '1 / 1';
    }

    function applyResultPreviewLayout(panel, value) {
      const [width, height] = cssAspectRatio(value).split(' / ').map(Number);
      const ratio = width > 0 && height > 0 ? width / height : 1;
      const sizes = [[9 / 16, 220], [3 / 4, 240], [1, 280], [4 / 3, 320], [16 / 9, 400]];
      let itemWidth = sizes[0][1];
      for (let index = 1; index < sizes.length; index++) {
        const [lowerRatio, lowerWidth] = sizes[index - 1];
        const [upperRatio, upperWidth] = sizes[index];
        if (ratio <= lowerRatio) break;
        const progress = Math.min(1, (ratio - lowerRatio) / (upperRatio - lowerRatio));
        itemWidth = lowerWidth + (upperWidth - lowerWidth) * progress;
      }
      panel.style.setProperty('--result-width', `${Math.round(itemWidth)}px`);
      panel.style.setProperty('--result-columns', ratio < 1 ? '4' : ratio < 3 / 2 ? '3' : '2');
      panel.style.setProperty('--result-mobile-columns', ratio > 1 ? '1' : '2');
    }

    function updateTaskPromptLayout(promptNode) {
      // Keep the full prompt available to keyboard and screen-reader users; only CSS clamps it.
      const text = promptNode.querySelector('.task-prompt-text');
      if (text?.dataset.fullPrompt) text.title = text.dataset.fullPrompt;
    }

    function updateSubmitState() {
      document.getElementById('generateSubmit').disabled = submitting || Boolean(upload.preview || referenceImportRequest || state.draft.importFailed)
        || (!generationOptionsLoaded && !guestQuickDraft()) || (!state.draft.prompt.trim() && !state.draft.reference);
    }

    function guestQuickDraft() { return state.page === 'detail' && !state.loggedIn; }

    function renderParameterOptions() {
      picker.update(state.draft, choices, submitting || (!generationOptionsLoaded && !guestQuickDraft()));
      document.getElementById('costLabel').textContent = guestQuickDraft() ? t('generation.signInToEstimate') : estimatedCostLabel();
      const submit = document.getElementById('generateSubmit');
      const submitLabel = t(state.page === 'detail' ? 'generation.toStudio' : 'generation.submit');
      submit.title = submitLabel;
      submit.setAttribute('aria-label', submitLabel);
      document.getElementById('referenceImportError').classList.toggle('hidden', !state.draft.importFailed);
      document.getElementById('pricingRetry').classList.toggle('hidden', !pricingFailed);
      const button = document.getElementById('referenceUploadButton');
      const unavailable = (!referenceImageAvailable && !guestQuickDraft()) || upload.busy || submitting || Boolean(referenceImportRequest);
      button.setAttribute('aria-disabled', String(unavailable));
      button.title = t(guestQuickDraft() ? 'auth.signIn' : !referenceImageAvailable ? 'generation.referenceOff' : submitting
        ? 'generation.submitting' : unavailable ? 'generation.referenceUploadInProgress' : 'generation.addReference');
      button.setAttribute('aria-label', t('generation.addReference'));
      document.getElementById('referenceFileInput').disabled = unavailable;
      updateSubmitState();
    }

    function autoResizeTextarea() {
      const textarea = document.getElementById('generatePrompt');
      textarea.style.height = 'auto';
      textarea.style.height = `${Math.min(textarea.scrollHeight, 130)}px`;
    }

    // Reflow the detail draft after rotation: the same prompt may now wrap to more lines.
    window.addEventListener('resize', () => {
      if (state.page !== 'detail') return;
      syncDetailPromptToggle();
      if (previousDraft) autoResizeTextarea();
    }, { signal: lifecycle.signal });

    function updatePromptLengthHint() {
      const textarea = document.getElementById('generatePrompt');
      const hint = document.getElementById('promptLengthHint');
      if (!textarea || !hint) return;
      const length = textarea.value.length;
      hint.classList.toggle('visible', length > 0);
      hint.classList.toggle('over-limit', length > MAX_PROMPT_LENGTH);
      hint.textContent = length > MAX_PROMPT_LENGTH
        ? t('generation.promptTooLong', { p0: MAX_PROMPT_LENGTH })
        : t('generation.promptLength', { p0: length, p1: MAX_PROMPT_LENGTH });
    }

    function updateComposerState(forceExpanded = false) {
      const composer = document.getElementById('generateComposer');
      const textarea = document.getElementById('generatePrompt');
      const expanded = forceExpanded || document.activeElement === textarea || Boolean(textarea.value.trim())
        || Boolean(state.draft.reference || upload.preview);
      composer.classList.toggle('is-expanded', expanded);
      autoResizeTextarea();
    }

    const generationFilterOptions = {
      mode: [{ value: 'all', labelKey: "generation.allModes", en: 'All models' }, { value: '通用模型', labelKey: "generation.generalModel", en: 'General model' }, { value: '写实模型', labelKey: "generation.realisticModel", en: 'Realistic model' }, { value: '动漫模型', labelKey: "generation.animeModel", en: 'Anime model' }],
      operation: [{ value: 'all', labelKey: "generation.allStatuses", en: 'All statuses' }, { value: '已完成', labelKey: "generation.completed", en: 'Completed' }, { value: '失败', labelKey: "generation.failed", en: 'Failed' }, { value: '生成中', labelKey: "generation.generating", en: 'Generating' }]
    };
    const generationFilterKeys = { '生成模式': 'mode', '操作类型': 'operation' };
    let openGenerationMenu = null;
    const generationOptionLabel = option => t(option.labelKey);
    const generationTimePicker = mountDateRangePicker(document.getElementById('generationTimeFilter'), {
      mode: 'date-range', locale: getLocale().startsWith('en') ? 'en' : 'zh', presets: ['today', '7d', 'all'],
      applyPresetImmediately: true,
      onApply: range => {
        state.generationFilters.time = range.from || range.to ? 'custom' : 'all';
        state.generationFilters.timeFrom = range.from;
        state.generationFilters.timeTo = range.to;
        applyGenerationFilters();
      }
    });
    onLocaleChange(() => updatePromptLengthHint(), lifecycle.signal);
    onLocaleChange(locale => generationTimePicker.setLocale(locale.startsWith('en') ? 'en' : 'zh'), lifecycle.signal);

    function applyGenerationFilters() {
      const filters = state.generationFilters;
      const tasks = [...document.querySelectorAll('#timeline .task')];
      let visibleCount = 0;
      tasks.forEach(task => {
        const prompt = task.querySelector('.task-prompt')?.textContent?.toLowerCase() || '';
        const taskTime = Date.parse(task.dataset.createdAt || '');
        const from = filters.timeFrom ? new Date(`${filters.timeFrom}T00:00:00`).getTime() : -Infinity;
        const to = filters.timeTo ? new Date(`${filters.timeTo}T23:59:59.999`).getTime() : Infinity;
        const matchesTime = filters.time === 'all' || (Number.isFinite(taskTime) && taskTime >= from && taskTime <= to);
        const matches = (!filters.query || prompt.includes(filters.query.toLowerCase()))
          && matchesTime
          && (filters.mode === 'all' || task.dataset.mode === filters.mode)
          && (filters.operation === 'all' || task.dataset.operation === filters.operation);
        task.hidden = !matches;
        if (matches) visibleCount += 1;
      });
      document.querySelector('.generation-main')?.classList.toggle('has-single-task', tasks.length === 1);
      let empty = document.querySelector('#timeline .generation-empty');
      if (!tasks.length || visibleCount) { empty?.remove(); return; }
      if (!empty) {
        empty = document.createElement('div');
        empty.className = 'generation-empty';
        bindText(empty, () => t("generation.noMatchingTasks"));
        document.getElementById('timeline').appendChild(empty);
      }
    }

    function closeGenerationMenu() {
      openGenerationMenu?.remove();
      openGenerationMenu = null;
      document.querySelectorAll('.generation-filter').forEach(button => button.classList.remove('active'));
    }

    function collapseGenerationSearch() {
      document.getElementById('generationSearchControl').classList.remove('expanded');
      document.getElementById('generationSearchPanel').classList.add('hidden');
      document.getElementById('generationSearch').classList.remove('hidden');
      document.getElementById('generationSearchInput').value = '';
      state.generationFilters.query = '';
      applyGenerationFilters();
    }

    function openGenerationFilter(button) {
      if (openGenerationMenu) { closeGenerationMenu(); return; }
      const key = generationFilterKeys[button.dataset.filterName];
      const menu = document.createElement('div');
      menu.className = 'generation-filter-menu';
      const rect = button.getBoundingClientRect();
      menu.style.top = `${rect.bottom + 8}px`;
      menu.style.left = `${Math.max(8, rect.right - 160)}px`;
      menu.innerHTML = generationFilterOptions[key].map(option => `<button type="button" data-value="${option.value}" class="${state.generationFilters[key] === option.value ? 'active' : ''}">${generationOptionLabel(option)}</button>`).join('');
      menu.addEventListener('click', event => {
        const option = event.target.closest('button');
        if (!option) return;
        state.generationFilters[key] = option.dataset.value;
        button.querySelector('.filter-label').textContent = generationOptionLabel(generationFilterOptions[key].find(item => item.value === option.dataset.value));
        closeGenerationMenu();
        applyGenerationFilters();
      });
      document.body.appendChild(menu);
      openGenerationMenu = menu;
      button.classList.add('active');
    }

    const starterPrompts = [
      { image: 'assets/inspiration/portrait-03.webp', key: 'generation.starter1' },
      { image: 'assets/inspiration/photography-08.webp', key: 'generation.starter2' },
      { image: 'assets/inspiration/design-04.webp', key: 'generation.starter3' }
    ];

    function persistCurrentSession() {
      if (!state.currentSessionId) return;
      const clone = document.getElementById('timeline').cloneNode(true);
      clone.querySelector('.generation-empty')?.remove();
      // Blob URLs are process-local and cannot survive a refresh. Assets are
      // reloaded from the authenticated API when a task is restored.
      clone.querySelectorAll('.generated-assets').forEach(node => node.remove());
      clone.querySelectorAll('.task[hidden]').forEach(task => task.removeAttribute('hidden'));
      sessionTimelines.set(state.currentSessionId, clone.innerHTML);
      persistSessions();
    }

    function persistSessions() {
      if (!sessionsStorageKey || !state.authToken) return;
      try {
        const rows = [...document.querySelectorAll('.session-row')].map(row => ({
          id: row.dataset.sessionId,
          name: row.querySelector('.session-item')?.textContent || ''
        }));
        const sessions = rows.map(row => ({ ...row, html: sessionTimelines.get(row.id) || '' }));
        localStorage.setItem(sessionsStorageKey, JSON.stringify(sessions));
      } catch (error) { /* Storage may be disabled. */ }
    }

    async function restoreSessions() {
      // The old cache is only migration evidence. Never restore cached HTML as live tasks.
      historyReady = false;
    }

    function clearGenerationHistory() {
      // A detail draft can only restore the previous composer within the same signed-in session.
      closeQuickComposer(true);
      upload.reset();
      generationOptionsLoaded = pricingFailed = referenceImageAvailable = generationAvailable = false;
      pricingVersion = null;
      if (state.pendingIntent?.type !== 'transfer') state.draft = newGenerationDraft();
      applyDraft();
      personalHome?.reset();
      closeProfile(false);
      document.getElementById('profileIdentityForm').reset();
      for (const id of ['profileEmail', 'profileStatus', 'profileCreatedAt', 'profileIdentityMessage']) document.getElementById(id).textContent = '';
      creditHistoryVersion += 1; creditHistoryLoading = false;
      creditHistoryBackdrop.classList.add('hidden'); creditHistoryContent.replaceChildren();
      redeemBackdrop.classList.add('hidden'); document.getElementById('redeemCode').value = '';
      taskPolls.forEach(id => clearTimeout(id));
      taskPolls.clear();
      closeImagePreview();
      assetUrls.forEach(url => URL.revokeObjectURL(url));
      assetUrls.clear();
      assetTypes.clear();
      sessionTimelines.clear();
      serverTasks.clear();
      historyReady = false;
      document.querySelectorAll('.session-row').forEach(row => row.remove());
      sessionsStorageKey = '';
      renderNewConversationState();
    }

    async function restoreServerHistory() {
      const token = state.authToken;
      try {
      let saved;
      try { saved = JSON.parse(localStorage.getItem(sessionsStorageKey) || '[]'); } catch { saved = []; }
      if (Array.isArray(saved) && saved.length && !localStorage.getItem(`${sessionsStorageKey}:before-server-migration`)) {
        localStorage.setItem(`${sessionsStorageKey}:before-server-migration`, JSON.stringify(saved));
      }
      const legacy = (Array.isArray(saved) ? saved : []).filter(item => typeof item.html === 'string').map(item => ({
        name: item.name,
        taskIds: [...new Set([...item.html.matchAll(/data-task-id="([0-9a-f-]{36})"/g)].map(match => match[1]))]
      }));
      const sessionResponse = await fetch('/api/user/generation/sessions/restore', {
        method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, body: JSON.stringify(legacy)
      });
      if (!sessionResponse.ok) throw new Error('Session history unavailable');
      const sessions = await sessionResponse.json();
      const response = await fetch('/api/user/generation/tasks', { headers: { Authorization: `Bearer ${token}` } });
      if (!response.ok) throw new Error('History unavailable');
      const tasks = await response.json();
      if (token !== state.authToken) return;
      const previous = state.currentSessionId;
      const processingTaskIds = [];
      taskPolls.forEach(clearTimeout); taskPolls.clear(); serverTasks.clear(); sessionTimelines.clear();
      document.querySelectorAll('.session-row').forEach(row => row.remove());
      state.currentSessionId = null;
      for (const session of [...sessions].reverse()) {
        createSessionFromPrompt(session.title, session.id);
        const row = document.querySelector(`[data-session-id="${session.id}"]`);
        row.dataset.latestAt = session.latest_at;
        row.querySelector('.session-item').textContent = session.title;
        const timeline = document.getElementById('timeline'); timeline.innerHTML = '';
        // The API does not guarantee a stable order. Always render the
        // conversation timeline oldest-first so refresh/login produces the
        // same history order every time.
        const sessionTasks = tasks
          .filter(task => task.sessionId === session.id)
          .sort((a, b) => (Date.parse(a.createdAt) || 0) - (Date.parse(b.createdAt) || 0) || String(a.id).localeCompare(String(b.id)));
        for (const task of sessionTasks) {
          const article = document.createElement('article'); article.className = 'task'; article.dataset.taskId = task.id;
          article.innerHTML = '<time class="task-created-at"></time><div class="task-prompt"></div><div class="status-line"></div><div class="progress-bar"><span></span></div>';
          const processing = updateTaskStatus(task, article); timeline.append(article);
          if (processing) processingTaskIds.push({ taskId: task.id, sessionId: session.id });
        }
        addDateHeadings(timeline);
        persistCurrentSession();
      }
      historyReady = true;
      sortSessionRows();
      // Restoring history must not implicitly open a conversation. The
      // generation module always starts in a clean “new conversation” state;
      // users can explicitly open any persisted session from the sidebar.
      // Keep the previous session id only as migration context while the
      // server-backed session list is rebuilt above.
      void previous;
      renderNewConversationState();
      // Refresh tasks that were still active when the page was reloaded.
      // Without this, the restored HTML kept the old “processing” label
      // forever because only newly submitted tasks started polling.
      for (const { taskId, sessionId } of processingTaskIds) {
        void pollGenerationTask(taskId, sessionId);
      }
      } catch (error) {
        if (token === state.authToken) showToast(() => t("errors.historyLoad"));
      }
    }

    function sortSessionRows() {
      const rows = [...document.querySelectorAll('.session-row')].sort((a,b) =>
        (Date.parse(b.dataset.latestAt) || 0) - (Date.parse(a.dataset.latestAt) || 0) || b.dataset.sessionId.localeCompare(a.dataset.sessionId));
      let anchor = document.querySelector('.session-label');
      for (const row of rows) { anchor.after(row); anchor = row; }
    }

    function addDateHeadings(timeline) {
      timeline.querySelectorAll('.date-heading').forEach(node => node.remove());
      let day = '';
      timeline.querySelectorAll('.task').forEach(article => {
        const next = article.dataset.createdAt ? new Date(article.dataset.createdAt).toLocaleDateString('sv-SE') : '';
        if (next && next !== day) {
          const heading = document.createElement('h2'); heading.className = 'date-heading'; bindText(heading,()=>formatDate(article.dataset.createdAt));
          article.before(heading); day = next;
        }
      });
    }

    function renderNewConversationState() {
      changeDraftContext();
      const english = document.documentElement.lang === 'en';
      state.currentSessionId = null;
      state.generationFilters = { query: '', time: 'all', timeFrom: '', timeTo: '', mode: 'all', operation: 'all' };
      generationTimePicker.setRange({ from: '', to: '' });
      document.getElementById('generationSearchInput').value = '';
      document.getElementById('generationSearchControl').classList.remove('expanded');
      document.getElementById('generationSearchPanel').classList.add('hidden');
      document.getElementById('generationSearch').classList.remove('hidden');
      closeGenerationMenu();
      updateGenerationFilterLabels();
      document.querySelectorAll('.session-row').forEach(row => row.classList.remove('active'));
      document.querySelector('.generation-main').classList.add('is-empty');
      document.getElementById('timeline').innerHTML = `
        <section class="empty-session" aria-labelledby="emptySessionTitle">
          <h1 id="emptySessionTitle">${h("generation.emptyTitle")}</h1>
          <p class="empty-session-copy">${h("generation.emptyCopy")}</p>
          <div class="starter-prompts">${starterPrompts.map((item, index) => `<button class="starter-prompt" type="button" data-starter-index="${index}"><img src="${item.image}" alt=""><span>${h(item.key)}</span></button>`).join('')}</div>
        </section>`;
      if (window.lucide) lucide.createIcons();
    }

    function createSessionFromPrompt(prompt, sessionId = crypto.randomUUID()) {
      changeDraftContext();
      const english = document.documentElement.lang === 'en';
      const normalized = prompt.replace(/\s+/g, ' ').trim() || (t("generation.referenceCreation"));
      const limit = 14;
      const characters = [...normalized];
      const name = characters.length > limit ? `${characters.slice(0, limit).join('')}…` : normalized;
      const row = document.createElement('div');
      row.className = 'session-row active';
      row.dataset.sessionId = sessionId;
      row.dataset.latestAt = new Date().toISOString();
      row.innerHTML = `<span class="session-thumb hidden"><img alt=""></span><button class="session-item" type="button"></button><button class="icon-btn session-rename" type="button"><i data-lucide="pencil" aria-hidden="true"></i></button><button class="icon-btn session-delete" type="button"><i data-lucide="trash-2" aria-hidden="true"></i></button>`;
      row.querySelector('.session-item').textContent = name;
      bindAttr(row.querySelector('.session-rename'), 'aria-label', () => `${t("common.rename")} ${name}`);
      bindAttr(row.querySelector('.session-delete'), 'aria-label', () => `${t("common.delete")} ${name}`);
      document.querySelectorAll('.session-row').forEach(item => item.classList.remove('active'));
      document.querySelector('.session-label').insertAdjacentElement('afterend', row);
      state.currentSessionId = sessionId;
      sessionTimelines.set(sessionId, '');
      persistSessions();
      document.querySelector('.generation-main').classList.remove('is-empty');
      document.getElementById('timeline').innerHTML = '';
      if (window.lucide) lucide.createIcons();
      return sessionId;
    }

    function loadSession(sessionId) {
      if (!sessionTimelines.has(sessionId)) return;
      if(state.currentSessionId!==sessionId) changeDraftContext();
      persistCurrentSession();
      state.currentSessionId = sessionId;
      document.querySelectorAll('.session-row').forEach(row => row.classList.toggle('active', row.dataset.sessionId === sessionId));
      document.querySelector('.generation-main').classList.remove('is-empty');
      document.getElementById('timeline').innerHTML = sessionTimelines.get(sessionId);
      refreshMessages(document.getElementById('timeline'));
      addDateHeadings(document.getElementById('timeline'));
      for(const node of document.querySelectorAll('#timeline [data-task-id]')){const task=serverTasks.get(node.dataset.taskId);if(task)updateTaskStatus(task,node);}
      if (window.lucide) lucide.createIcons();
      applyGenerationFilters();
      document.querySelectorAll('#timeline [data-task-id]').forEach(node => {
        if (!node.dataset.taskId.startsWith('pending-')) pollGenerationTask(node.dataset.taskId, sessionId);
      });
    }

    async function pollGenerationTask(taskId, generationSessionId) {
      const token = state.authToken;
      if (!token) return;
      clearTimeout(taskPolls.get(taskId));
      taskPolls.delete(taskId);
      try {
        const response = await fetch(`/api/user/generation/tasks/${taskId}`, {
          headers: { Authorization: `Bearer ${state.authToken}` }
        });
        if (response.status === 404 || response.status === 401) return;
        if (!response.ok) throw new UiError("errors.taskStatus");
        const task = await response.json();
        if (token !== state.authToken || !sessionTimelines.has(generationSessionId)) return;
        const host = state.currentSessionId === generationSessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== generationSessionId) host.innerHTML = sessionTimelines.get(generationSessionId) || '';
        const article = host.querySelector(`[data-task-id="${taskId}"]`);
        if (!article) return;
        const processing = updateTaskStatus(task, article);
        if (state.currentSessionId === generationSessionId) {
          if (window.lucide) lucide.createIcons();
          persistCurrentSession();
          applyGenerationFilters();
          if (['succeeded', 'partially_succeeded'].includes(task.status)) {
            await renderTaskAssets(taskId, article, generationSessionId);
          }
        } else {
          sessionTimelines.set(generationSessionId, host.innerHTML);
          persistSessions();
        }
        if (token !== state.authToken) return;
        if (processing) taskPolls.set(taskId, setTimeout(() => pollGenerationTask(taskId, generationSessionId), 5000));
        else await validateStoredSession();
      } catch (error) {
        if (token !== state.authToken || !sessionTimelines.has(generationSessionId)) return;
        showToast(() => t("errors.taskStatusRetry"));
        taskPolls.set(taskId, setTimeout(() => pollGenerationTask(taskId, generationSessionId), 5000));
      }
    }

    function updateTaskStatus(task, article) {
        serverTasks.set(task.id, task);
        article.dataset.createdAt = task.createdAt;
        article.dataset.time = new Date(task.createdAt).toDateString() === new Date().toDateString() ? 'today' : 'older';
        let time = article.querySelector('.task-created-at');
        if (!time) { time = document.createElement('time'); time.className = 'task-created-at'; article.prepend(time); }
        time.dateTime = task.createdAt;
        bindText(time, () => new Date(task.createdAt).toLocaleString(getLocale(), { year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit' }));
        const promptNode = article.querySelector('.task-prompt');
        let promptTextNode = promptNode.querySelector('.task-prompt-text');
        if (!promptTextNode) {
          promptTextNode = document.createElement('span');
          promptTextNode.className = 'task-prompt-text';
        }
        let paramsNode = promptNode.querySelector('.task-params');
        if (!paramsNode) {
          paramsNode = document.createElement('span');
          paramsNode.className = 'task-params';
        }
        promptNode.replaceChildren(promptTextNode, paramsNode);
        promptTextNode.dataset.fullPrompt = task.prompt;
        promptTextNode.textContent = task.prompt;
        promptNode.removeAttribute('title');
        bindText(paramsNode, () => taskPromptMeta(task) + (task.privateContent ? (t("generation.privateSuffixTrimmed")) : ''));
        updateTaskPromptLayout(promptNode);
        const english = document.documentElement.lang === 'en';
        const status = article.querySelector('.status-line');
        const statusText = {
          queued: t("generation.queued"),
          running: t("generation.running"),
          reviewing: t("generation.reviewing"),
          succeeded: t("generation.completedCredits", {p0: task.chargedPoints}),
          partially_succeeded: t("generation.partialCredits", {p0: task.chargedPoints}),
          failed: t("generation.failedReleased"),
          rejected: t("generation.rejectedReleased"),
          cancelled: t("generation.cancelledReleased")
        };
        const terminal = task.status.includes('succeeded') || ['failed', 'rejected', 'cancelled'].includes(task.status);
        // The provider does not report real per-image progress. Keep this an
        // explicitly conservative activity indicator rather than implying the
        // image payload is almost ready while signed URLs are still downloading.
        const percent = terminal ? (task.status.includes('succeeded') ? 100 : 0) : Math.min(75, Math.max(8, Math.floor((Date.now() - new Date(task.createdAt).getTime()) / 12000)));
        status.innerHTML = `<i data-lucide="${['queued', 'running', 'reviewing'].includes(task.status) ? 'loader-circle' : task.status.includes('succeeded') ? 'circle-check' : 'circle-x'}" aria-hidden="true"></i>${statusText[task.status] || task.status}`;
        const processing = ['queued', 'running', 'reviewing'].includes(task.status);
        article.querySelector('.task-actions')?.remove();
        if (terminal) {
          article.querySelectorAll('.progress-bar,.progress-meta,.progress-percent').forEach(node => node.remove());
          const actions = document.createElement('div');
          actions.className = 'task-actions';
          actions.innerHTML = `<button type="button" data-task-action="edit"><i data-lucide="square-pen" aria-hidden="true"></i><span>${h("generation.editAgain")}</span></button><button type="button" data-task-action="retry"><i data-lucide="refresh-cw" aria-hidden="true"></i><span>${h("generation.retry")}</span></button><button type="button" data-task-action="delete"><i data-lucide="trash-2" aria-hidden="true"></i><span>${h("common.delete")}</span></button>`;
          if (task.status.includes('succeeded')) {
            const privacy = document.createElement('button');
            privacy.type = 'button'; privacy.dataset.taskAction = 'privacy';
            privacy.setAttribute('aria-pressed', String(Boolean(task.privateContent)));
            privacy.innerHTML = `<i data-lucide="${task.privateContent ? 'lock-keyhole' : 'shield'}" aria-hidden="true"></i>`;
            const privacyLabel = document.createElement('span');
            bindText(privacyLabel, () => task.privateContent ? (t("generation.private")) : (t("generation.makePrivate")));
            privacy.append(privacyLabel);
            bindAttr(privacy, 'title', () => task.privateContent ? t("generation.removePrivacyHelp") : t("generation.makePrivateHelp"));
            actions.append(privacy);
          }
          article.append(actions);
          if (window.lucide) lucide.createIcons({ attrs: { width: 16, height: 16, 'stroke-width': 1.8 } });
        }
        status.classList.toggle('processing', processing);
        status.classList.toggle('error', !processing && !task.status.includes('succeeded'));
        article.dataset.status = task.status;
        const progress = article.querySelector('.progress-bar');
        if (progress) progress.dataset.state = processing ? 'processing' : task.status.includes('succeeded') ? 'success' : 'failed';
        const percentNode = article.querySelector('.progress-percent');
        if (percentNode) percentNode.textContent = `${percent}%`;
        let placeholders = article.querySelector('.generation-placeholders');
        if (processing) {
          if (!placeholders) { placeholders = document.createElement('div'); placeholders.className = 'generation-placeholders'; article.append(placeholders); }
          const count = Math.max(1, Number(task.imageCount || 1));
          placeholders.className = 'generation-placeholders';
          placeholders.style.setProperty('--task-ratio', cssAspectRatio(task.aspectRatio));
          applyResultPreviewLayout(placeholders, task.aspectRatio);
          placeholders.innerHTML = Array.from({ length: count }, (_, index) => `<div class="generation-placeholder" style="--delay:${index * 120}ms"><span>${percent}%</span></div>`).join('');
        } else placeholders?.remove();
        article.dataset.operation = processing ? '生成中' : task.status.includes('succeeded') ? '已完成' : '失败';
        return processing;
    }

    async function renderTaskAssets(taskId, article, generationSessionId) {
      const token = state.authToken;
      article.querySelector('.generated-assets')?.remove();
      const response = await fetch(`/api/user/generation/tasks/${taskId}/assets`, {
        headers: { Authorization: `Bearer ${state.authToken}` }
      });
      if (!response.ok) return;
      const assets = await response.json();
      if (token !== state.authToken) return;
      const panel = document.createElement('div');
      panel.className = 'generated-assets';
      const taskRatio = serverTasks.get(taskId)?.aspectRatio;
      applyResultPreviewLayout(panel, taskRatio);
      let useImageRatio = !/^[1-9]\d*\s*:\s*[1-9]\d*$/.test(String(taskRatio || ''));
      for (const asset of assets) {
        const card = document.createElement('div');
        card.className = 'generated-asset';
        card.innerHTML = '';
        if (asset.downloadable) {
          let url = assetUrls.get(asset.id);
          if (!url) {
            const imageResponse = await fetch(`/api/user/generation/assets/${asset.id}/download`, { headers: { Authorization: `Bearer ${token}` } });
            if (!imageResponse.ok) throw new Error('Image unavailable');
            const blob = await imageResponse.blob();
            const mime = await imageMime(blob);
            if (token !== state.authToken) return;
            url = URL.createObjectURL(blob.slice(0, blob.size, mime));
            assetUrls.set(asset.id, url);
            assetTypes.set(url, mime);
          }
          {
            const image = document.createElement('img');
            if (useImageRatio) {
              useImageRatio = false;
              image.addEventListener('load', () => {
                if (image.naturalWidth && image.naturalHeight) applyResultPreviewLayout(panel, `${image.naturalWidth}:${image.naturalHeight}`);
              }, { once: true });
            }
            image.src = url; bindAttr(image, 'alt', () => t("generation.result"));
            const preview = document.createElement('button'); preview.className = 'result-preview'; preview.type = 'button'; preview.dataset.source = url; bindAttr(preview, 'aria-label', () => t("generation.previewFullSize")); preview.append(image);
            card.prepend(preview);
          }
        }
        panel.append(card);
      }
      article.append(panel);
      const actions = article.querySelector('.task-actions');
      if (actions) article.append(actions);
      if (state.currentSessionId === generationSessionId) { persistCurrentSession(); if (window.lucide) lucide.createIcons(); }
    }

    async function importPublicReference(source) {
      if (referenceImportRequest) return;
      const context = draftContextVersion;
      const draft = state.draft;
      delete draft.importFailed;
      const current = () => context === draftContextVersion && draft === state.draft;
      const pending = (async () => {
        if (!generationOptionsLoaded && !await loadGenerationOptions()) throw new Error('Options unavailable');
        if (!current()) return;
        if (!referenceImageAvailable) throw new UiError('generation.referenceCapabilityUnavailable');
        const response = await window.fetch(source);
        if (!response.ok) throw new Error('Image unavailable');
        const blob = await response.blob();
        const type = await imageMime(blob);
        if (!current()) return;
        upload.upload(new File([blob], 'inspiration-reference.' + imageExtension(type), { type }));
        if (!upload.preview && !draft.reference) throw new Error('Image not imported');
      })();
      referenceImportRequest = pending;
      renderParameterOptions();
      try { await pending; }
      catch (error) {
        if (current()) {
          draft.importFailed = source;
          showToast(() => errorText(error, 'errors.referenceUpload'));
        }
      } finally {
        if (referenceImportRequest === pending) {
          referenceImportRequest = null;
          renderParameterOptions();
        }
      }
    }
    async function submitGeneration(retryTask = null) {
      if (submitting) return;
      if (upload.busy || referenceImportRequest) { showToast(()=>t('generation.referenceUploadInProgress')); return; }
      if (upload.preview || state.draft.importFailed) { showToast(() => t('generation.refUploadFailed')); return; }
      if (!historyReady) { showToast(() => t("errors.historyNotReady")); return; }
      const displayedPricingVersion = pricingVersion;
      const pricingToken = state.authToken;
      const context = draftContextVersion;
      const draft = retryTask ? draftFromTask(retryTask) : { ...state.draft };
      submitting = true;
      renderParameterOptions();
      let pricingReady;
      try { pricingReady = await loadGenerationOptions(); }
      finally { submitting = false; renderParameterOptions(); }
      if (!pricingReady || pricingToken !== state.authToken || context !== draftContextVersion) return;
      if (!retryTask && (draft.reference !== state.draft.reference || draft.prompt !== state.draft.prompt)) return;
      if (displayedPricingVersion !== pricingVersion ||
          Object.keys(choices).some(key => !choices[key].includes(draft[key]))) {
        showToast(() => t("errors.pricingChanged"));
        return;
      }
      const acceptedPricingVersion = pricingVersion;
      const token = state.authToken;
      const enteredPrompt = draft.prompt.trim();
      if (!enteredPrompt && !draft.reference) return;
      if (typeof generationAvailable !== 'undefined' && !generationAvailable) { showToast(()=>t('generation.noModelRoute')); return; }
      if (draft.reference && !referenceImageAvailable) { showToast(()=>t('errors.referenceUnavailable')); return; }
      if (enteredPrompt.length > 8000) {
        updatePromptLengthHint();
        showToast(() => t('generation.promptTooLong', { p0: 8000 }));
        document.getElementById('generatePrompt').focus();
        return;
      }
      const prompt = enteredPrompt || (t("generation.referencePrompt"));
      const generationSessionId = retryTask?.sessionId || state.currentSessionId || createSessionFromPrompt(prompt);
      if (state.currentSessionId !== generationSessionId) loadSession(generationSessionId);
      const taskCount = draft.count;
      const generationRatio = draft.ratio;
      const localTaskId = `pending-${Date.now()}`;
      const article = document.createElement('article');
      article.className = 'task';
      article.dataset.taskId = localTaskId;
        article.dataset.time = 'today';
        article.dataset.createdAt = new Date().toISOString();
      article.dataset.mode = state.draft.model;
      article.dataset.operation = '生成中';
      article.innerHTML = `<div class="task-prompt"></div><div class="status-line processing"><i data-lucide="loader-circle" aria-hidden="true"></i>${h("generation.submitting")}</div><div class="progress-bar"><span></span></div>`;
      const promptNode = article.querySelector('.task-prompt');
      promptNode.innerHTML = `<span class="task-prompt-text"></span><span class="task-params"></span>`;
      promptNode.querySelector('.task-prompt-text').dataset.fullPrompt = prompt;
      promptNode.querySelector('.task-prompt-text').textContent = prompt;
      const reservedPoints = estimatedPoints(draft, pointsByResolution);
      bindText(promptNode.querySelector('.task-params'), () => taskPromptMeta({
        aspectRatio: draft.ratio, resolution: draft.resolution, imageCount: taskCount, reservedPoints, imageParameters: draft
      }));
      document.getElementById('timeline').appendChild(article);
      updateTaskPromptLayout(promptNode);
      if (window.lucide) lucide.createIcons();
      persistCurrentSession();
      article.scrollIntoView({ behavior: 'smooth', block: 'center' });
      submitting = true;
      renderParameterOptions();
      try {
        const response = await fetch('/api/user/generation/tasks', {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${token}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': crypto.randomUUID()
          },
          body: JSON.stringify({
            prompt,
            aspectRatio: generationRatio,
            resolution: draft.resolution,
            imageCount: taskCount,
            referenceObjectKey: draft.reference,
            sessionId: generationSessionId,
            pricingVersion: acceptedPricingVersion,
            privateContent: Boolean(draft.privateContent),
            sourceTaskId: draft.sourceTaskId || null,
            quality: draft.quality || 'auto', outputFormat: draft.outputFormat || 'png',
            outputCompression: draft.outputFormat === 'png' ? null : draft.outputCompression,
            background: draft.background || 'opaque'
          })
        });
        const result = await response.json();
        if (token !== state.authToken || !sessionTimelines.has(generationSessionId)) return;
        if (!response.ok) {
          if (result.code === 'PRICING_CHANGED') await loadGenerationOptions();
          throw apiError(result, "errors.taskCreate");
        }
        article.dataset.taskId = result.id;
        // The user may switch conversations while the POST is in flight.
        const host = state.currentSessionId === generationSessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== generationSessionId) host.innerHTML = sessionTimelines.get(generationSessionId) || '';
        const target = host.querySelector(`[data-task-id="${localTaskId}"]`) || article;
        target.dataset.taskId = result.id;
        updateTaskStatus(result, target);
        addDateHeadings(host);
        sessionTimelines.set(generationSessionId, host.innerHTML);
        const row = document.querySelector(`[data-session-id="${generationSessionId}"]`);
        if (row) row.dataset.latestAt = result.createdAt;
        sortSessionRows();
        state.creditsRemaining = Math.max(0, state.creditsRemaining - result.reservedPoints);
        updateQuota();
        persistCurrentSession();
        showToast(() => t("generation.taskQueued"));
        await pollGenerationTask(result.id, generationSessionId);
      } catch (error) {
        if (token !== state.authToken || !sessionTimelines.has(generationSessionId)) return;
        const host = state.currentSessionId === generationSessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== generationSessionId) host.innerHTML = sessionTimelines.get(generationSessionId) || '';
        const target = host.querySelector(`[data-task-id="${localTaskId}"]`) || article;
        target.dataset.operation = '失败';
        target.querySelector('.status-line').className = 'status-line error';
        bindText(target.querySelector('.status-line'), () => error instanceof Error ? errorText(error) : (t("errors.taskCreate")));
        target.querySelector('.progress-bar')?.remove();
        sessionTimelines.set(generationSessionId, host.innerHTML);
        persistSessions();
        showToast(() => error instanceof Error ? errorText(error) : t("errors.taskCreate"));
        if (window.lucide) lucide.createIcons();
      } finally {
        submitting = false;
        renderParameterOptions();
        if (token === state.authToken) persistCurrentSession();
      }
      applyGenerationFilters();
    }

    document.querySelectorAll('[data-route]').forEach(button => button.addEventListener('click', () => {
      if (button.dataset.route === 'login' && state.loggedIn) return showToast(() => t("auth.alreadySignedIn"));
      route(button.dataset.route);
    }));
    document.getElementById('inspirationSearch').addEventListener('input', event => {
      state.query = event.target.value;
      document.getElementById('searchClear').classList.toggle('hidden', !state.query);
      renderMasonry();
    });
    document.getElementById('inspirationSearch').addEventListener('focus', () => {
      renderSearchHistory();
      document.getElementById('searchHistoryPanel').classList.remove('hidden');
    });
    document.getElementById('inspirationSearch').addEventListener('keydown', event => {
      if (event.key === 'Enter') {
        event.preventDefault();
        commitInspirationSearch(event.currentTarget.value);
      }
      if (event.key === 'Escape') document.getElementById('searchHistoryPanel').classList.add('hidden');
    });
    document.getElementById('searchHistoryPanel').addEventListener('click', event => event.stopPropagation());
    document.getElementById('searchHistoryClear').addEventListener('click', () => {
      searchHistory = [];
      saveSearchHistory();
      renderSearchHistory();
    });
    document.getElementById('searchClear').addEventListener('click', () => { state.query = ''; document.getElementById('inspirationSearch').value = ''; document.getElementById('searchClear').classList.add('hidden'); renderMasonry(); });
    document.getElementById('resetSearch').addEventListener('click', () => { state.query = ''; document.getElementById('inspirationSearch').value = ''; renderMasonry(); });
    document.getElementById('detailClose').addEventListener('click', closePublicDetail);
    document.getElementById('detailPromptToggle').addEventListener('click', () => {
      const prompt = document.getElementById('detailPrompt'), toggle = document.getElementById('detailPromptToggle');
      const expanded = toggle.getAttribute('aria-expanded') === 'true';
      prompt.classList.toggle('prompt-text-collapsed', expanded);
      toggle.setAttribute('aria-expanded', String(!expanded));
      bindText(toggle, () => expanded ? t("generation.expandPrompt") : t("generation.collapsePrompt"));
    });
    document.getElementById('detailAuthorLink').addEventListener('click', event => {
      event.preventDefault(); const item = detailArtworks[state.selected]; if (item?.authorId) void openAuthorPage(item.authorId);
    });
    document.getElementById('likeButton').addEventListener('click', async () => {
      const item = detailArtworks[state.selected]; if (!item) return; const button = document.getElementById('likeButton'); const active = button.getAttribute('aria-pressed') === 'true'; button.disabled = true;
      try { renderSocialStatus(await socialRequest(`/api/user/social/inspirations/${item.id}/like`, { method: active ? 'DELETE' : 'PUT' })); } catch (error) { if (error.messageKey !== 'errors.signInRequired') showToast(() => errorText(error)); } finally { button.disabled = false; }
    });
    document.getElementById('favoriteButton').addEventListener('click', async () => {
      const item = detailArtworks[state.selected]; if (!item) return; const button = document.getElementById('favoriteButton'); const active = button.getAttribute('aria-pressed') === 'true'; button.disabled = true;
      try { renderSocialStatus(await socialRequest(`/api/user/social/inspirations/${item.id}/favorite`, { method: active ? 'DELETE' : 'PUT' })); } catch (error) { if (error.messageKey !== 'errors.signInRequired') showToast(() => errorText(error)); } finally { button.disabled = false; }
    });
    document.getElementById('detailFollow').addEventListener('click', async () => {
      const item = detailArtworks[state.selected]; if (!item?.authorId) return; const button = document.getElementById('detailFollow'); const active = button.getAttribute('aria-pressed') === 'true'; button.disabled = true;
      try { renderFollowButton(button, (await socialRequest(`/api/user/social/authors/${item.authorId}/follow`, { method: active ? 'DELETE' : 'PUT' })).following); } catch (error) { if (error.messageKey !== 'errors.signInRequired') showToast(() => errorText(error)); } finally { button.disabled = false; }
    });
    document.getElementById('prevArtwork').addEventListener('click', () => state.selected > 0 && openDetail(state.selected - 1));
    document.getElementById('nextArtwork').addEventListener('click', () => state.selected < detailArtworks.length - 1 && openDetail(state.selected + 1));
    document.getElementById('makeSame').addEventListener('click', () => transferToGenerate(false));
    document.getElementById('useReference').addEventListener('click', () => transferToGenerate(true));
    document.getElementById('copyPrompt').addEventListener('click', () => { navigator.clipboard?.writeText(detailArtworks[state.selected].prompt); showToast(() => t("generation.promptCopied")); });
    document.getElementById('downloadArtwork').addEventListener('click', () => state.loggedIn ? downloadCurrentArtwork() : (state.pendingIntent = { type: 'download' }, route('login', { skipAuth: true })));
    document.getElementById('generatePrompt').addEventListener('input', event => { state.draft.prompt = event.target.value; updateSubmitState(); updatePromptLengthHint(); updateComposerState(true); });
    document.getElementById('generatePrompt').addEventListener('focus', () => updateComposerState(true));
    document.getElementById('generatePrompt').addEventListener('blur', () => setTimeout(() => updateComposerState(), 80));
    document.getElementById('generateComposer').addEventListener('click', event => {
      if (event.target.closest('[data-remove-reference]')) { removeReferenceImage(); return; }
      if (!event.target.closest('button')) updateComposerState(true);
    });
    document.getElementById('generateSubmit').addEventListener('click', () =>
      state.page === 'detail' ? submitDetailGeneration() : submitGeneration());
    document.getElementById('importRetry').addEventListener('click', () => {
      if (state.draft.importFailed) void importPublicReference(state.draft.importFailed);
    });
    document.getElementById('importCancel').addEventListener('click', () => {
      delete state.draft.importFailed;
      renderParameterOptions();
      document.getElementById('generatePrompt').focus();
    });
    document.getElementById('pricingRetry').addEventListener('click', () => loadGenerationOptions());
    document.getElementById('referenceUploadButton').addEventListener('click', event => {
      if (guestQuickDraft()) {
        state.pendingIntent = { type: 'transfer', withReference: false };
        route('login', { skipAuth: true });
        return;
      }
      if (event.currentTarget.getAttribute('aria-disabled') === 'true') {
        showToast(event.currentTarget.title);
        return;
      }
      document.getElementById('referenceFileInput').click();
    });
    document.getElementById('referenceFileInput').addEventListener('change', event => {
      const file = event.target.files?.[0];
      event.target.value = '';
      if (file) upload.upload(file);
    });
    document.getElementById('newSession').addEventListener('click', () => {
      persistCurrentSession();
      state.draft = newGenerationDraft();
      applyDraft();
      renderNewConversationState();
    });
    document.getElementById('generationSearch').addEventListener('click', () => {
      document.getElementById('generationSearchControl').classList.add('expanded');
      const panel = document.getElementById('generationSearchPanel');
      panel.classList.remove('hidden');
      document.getElementById('generationSearch').classList.add('hidden');
      document.getElementById('generationSearchInput').focus();
    });
    document.getElementById('generationSearchInput').addEventListener('input', event => {
      state.generationFilters.query = event.target.value.trim();
      applyGenerationFilters();
    });
    document.getElementById('generationSearchInput').addEventListener('keydown', event => {
      if (event.key === 'Escape') collapseGenerationSearch();
    });
    document.getElementById('generationSearchClear').addEventListener('click', () => {
      state.generationFilters.query = '';
      document.getElementById('generationSearchInput').value = '';
      document.getElementById('generationSearchInput').focus();
      applyGenerationFilters();
    });
    document.querySelectorAll('.generation-filter').forEach(button => button.addEventListener('click', event => {
      event.stopPropagation();
      if (document.getElementById('generationSearchControl').classList.contains('expanded')) collapseGenerationSearch();
      openGenerationFilter(button);
    }));
    document.getElementById('accountMenuButton').addEventListener('click', event => {
      event.stopPropagation();
      const menu = document.getElementById('accountMenu');
      menu.classList.toggle('hidden');
      event.currentTarget.setAttribute('aria-expanded', String(!menu.classList.contains('hidden')));
    });
    document.getElementById('rechargeMenuButton').addEventListener('click', () => route('recharge'));
    document.getElementById('redeemMenuButton').addEventListener('click', () => route('redeem'));
    document.getElementById('billingMenuButton').addEventListener('click', () => route('billing'));
    document.getElementById('rechargeRedeemMenuButton').addEventListener('click', openRechargeRedeem);
    document.getElementById('rechargeRedeemClose').addEventListener('click', closeRechargeRedeem);
    document.getElementById('rechargeRedeemBackdrop').addEventListener('click', event => { if(event.target===event.currentTarget) closeRechargeRedeem(); });
    document.getElementById('rechargeTab').addEventListener('click',()=>switchRechargeRedeem('recharge'));
    document.getElementById('redeemTab').addEventListener('click',()=>switchRechargeRedeem('redeem'));
    document.getElementById('redeemPanel').addEventListener('submit', async event => { event.preventDefault(); const input=document.getElementById('redeemModalCode'),error=document.getElementById('redeemModalError'),button=document.getElementById('redeemModalSubmit'); const code=input.value.trim(); if(!code){bindText(error,()=>t("errors.codeRequired"));input.focus();return;} button.disabled=true; bindText(error, () => t("payment.redeeming")); try { const response=await fetch('/api/user/entitlements/redeem',{method:'POST',headers:{'Content-Type':'application/json',Authorization:`Bearer ${state.authToken}`},body:JSON.stringify({code})}); const result=await response.json().catch(()=>null); if(!response.ok)throw apiError(result, "errors.invalidRedemption"); await validateStoredSession(); bindText(error, () => t("payment.redeemedPoints", {p0: Number(result?.points||0).toLocaleString(getLocale())})); } catch(e){bindText(error, () => e instanceof Error?errorText(e):t("errors.redemptionFailed"));} finally{button.disabled=false;} });
    document.querySelectorAll('[data-account-back]').forEach(button => button.addEventListener('click', accountBack));
    document.getElementById('redeemPageForm').addEventListener('submit', submitRedeemPage);
    document.getElementById('rechargeContinue').addEventListener('click', () => route('generate'));
    document.querySelector('[data-billing-tab=orders]').addEventListener('click',()=>paymentUi.billing());
    document.querySelector('[data-billing-tab=credits]').addEventListener('click',loadBillingPage);
    document.getElementById('accountMenu').addEventListener('click', event => event.stopPropagation());
    listenDocument('click', event => {
      document.getElementById('accountMenu').classList.add('hidden');
      document.getElementById('accountMenuButton').setAttribute('aria-expanded', 'false');
      if (!event.target.closest('.generation-filter, .generation-filter-menu')) closeGenerationMenu();
      if (!event.target.closest('#generationSearchControl')) collapseGenerationSearch();

      if (!event.target.closest('.search-wrap')) document.getElementById('searchHistoryPanel').classList.add('hidden');
    });
    document.getElementById('themeMenuButton').addEventListener('click', () => {
      const options = document.getElementById('themeOptions');
      options.classList.toggle('hidden');
      document.getElementById('themeMenuButton').setAttribute('aria-expanded', String(!options.classList.contains('hidden')));
    });
    const themeStorageKey = 'dream-space-theme';
    const systemThemeQuery = window.matchMedia('(prefers-color-scheme: dark)');
    let themePreference = (() => {
      try { return ({'跟随系统':'system','浅色':'light','深色':'dark'})[localStorage.getItem(themeStorageKey)] || localStorage.getItem(themeStorageKey) || 'system'; } catch (error) { return 'system'; }
    })();
    function applyThemePreference(preference = themePreference) {
      themePreference = preference;
      const dark = preference === 'dark' || (preference === 'system' && systemThemeQuery.matches);
      document.body.classList.toggle('theme-dark', dark);
      document.documentElement.style.colorScheme = dark ? 'dark' : 'light';
      document.querySelectorAll('[data-theme]').forEach(item => item.classList.toggle('active', item.dataset.theme === preference));
      const themeNames = {system:t('theme.system'),light:t('theme.light'),dark:t('theme.dark')};
      document.getElementById('themeLabel').textContent = themeNames[preference];
      try { localStorage.setItem(themeStorageKey, preference); } catch (error) { /* File previews may disable storage. */ }
    }
    document.querySelectorAll('[data-theme]').forEach(button => button.addEventListener('click', () => {
      applyThemePreference(button.dataset.theme);
      document.getElementById('themeOptions').classList.add('hidden');
      document.getElementById('themeMenuButton').setAttribute('aria-expanded', 'false');
    }));
    systemThemeQuery.addEventListener?.('change', () => { if (themePreference === 'system') applyThemePreference('system'); }, { signal: lifecycle.signal });
    applyThemePreference(themePreference);
    const focusMessages = ['explore.thoughtDefault','explore.thoughtCraft','explore.thoughtAttempt','explore.thoughtBegin','explore.thoughtExpress','explore.thoughtCurious','explore.thoughtStep','explore.thoughtBeauty'];
    let focusIndex = -1;
    const setMotivation = (language, randomize = false) => {
      const messages = focusMessages;
      if (randomize || focusIndex < 0 || focusIndex >= messages.length) {
        let nextIndex = Math.floor(Math.random() * messages.length);
        if (messages.length > 1 && nextIndex === focusIndex) nextIndex = (nextIndex + 1) % messages.length;
        focusIndex = nextIndex;
      }
      const button = document.getElementById('dailyFocus');
      const windowElement = button.querySelector('.motivation-window');
      const textElement = document.getElementById('focusText');
      button.classList.remove('is-scrolling');
      bindText(textElement, () => t(messages[focusIndex]));
      requestAnimationFrame(() => {
        const overflow = Math.max(0, textElement.scrollWidth - windowElement.clientWidth);
        button.style.setProperty('--motivation-overflow', `${overflow}px`);
        button.classList.toggle('is-scrolling', overflow > 2);
      });
    };
    function updateGenerationFilterLabels() {
      const baseLabels = { time: t("common.time"), mode: t("generation.mode"), operation: t("generation.status") };
      document.querySelectorAll('.generation-filter').forEach(button => {
        const key = generationFilterKeys[button.dataset.filterName];
        const value = state.generationFilters[key];
        const option = generationFilterOptions[key].find(item => item.value === value);
        button.querySelector('.filter-label').textContent = value === 'all' ? baseLabels[key] : generationOptionLabel(option);
      });
    }
    const applyInterfaceLanguage = language => setLocale(language);
    document.getElementById('dailyFocus').addEventListener('click', () => setMotivation(getLocale(), true));
    setMotivation(getLocale(), true);
    bindText(document.getElementById('studioDate'), () => formatDate(new Date(), { month:'short',day:'numeric',weekday:'short' }));
    const legalBackdrop = document.getElementById('legalBackdrop');
    const openLegal = titleKey => {
      bindText(document.getElementById('legalTitle'), () => t("legal.namedTitle", {p0: t(titleKey)}));
      legalBackdrop.classList.remove('hidden');
      document.getElementById('legalClose').focus();
    };
    const closeLegal = () => legalBackdrop.classList.add('hidden');
    document.getElementById('legalMenuButton').addEventListener('click', () => openLegal("legal.platformTerms"));
    document.querySelectorAll('[data-legal]').forEach(button => button.addEventListener('click', event => { event.preventDefault(); openLegal(button.dataset.legal); }));
    document.getElementById('legalClose').addEventListener('click', closeLegal);
    legalBackdrop.addEventListener('click', event => { if (event.target === legalBackdrop) closeLegal(); });
    const creditHistoryBackdrop = document.getElementById('creditHistoryBackdrop');
    const creditHistoryButton = document.getElementById('creditHistoryButton');
    let creditHistoryTrigger = creditHistoryButton;
    const closeCreditHistory = () => { creditHistoryBackdrop.classList.add('hidden'); creditHistoryTrigger?.focus(); };
    document.getElementById('creditHistoryClose').addEventListener('click', closeCreditHistory);
    creditHistoryBackdrop.addEventListener('click', event => { if (event.target === creditHistoryBackdrop) closeCreditHistory(); });
    const announcementBackdrop = document.getElementById('announcementBackdrop');
    const announcementButton = document.getElementById('announcementButton');
    const announcementBadge = document.getElementById('announcementBadge');
    let announcementTrigger = announcementButton;
    const markAnnouncementsRead = items => {
      const ids = items.map(item => String(item.id));
      try { localStorage.setItem('dream-space-read-announcements', JSON.stringify(ids)); } catch { /* storage may be unavailable */ }
      announcementBadge.classList.add('hidden');
    };
    const closeAnnouncements = () => { announcementBackdrop.classList.add('hidden'); announcementTrigger?.focus(); };
    const loadAnnouncements = async (open = false) => {
      if (open) announcementBackdrop.classList.remove('hidden');
      const content = document.getElementById('announcementContent'); bindText(content, () => t("common.loading"));
      try {
        const response = await fetch('/api/user/announcements');
        if (!response.ok) throw new UiError("errors.announcementsLoad");
        const items = await response.json();
        let readIds = [];
        try { readIds = JSON.parse(localStorage.getItem('dream-space-read-announcements') || '[]'); } catch { /* ignore */ }
        const unread = items.filter(item => !readIds.includes(String(item.id)));
        announcementBadge.classList.toggle('hidden', unread.length === 0);
        content.innerHTML = items.length ? items.map(item => `<article class="user-announcement announcement-${item.level}"><small>${h("common.originalContent")}</small><h3>${String(item.title).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}</h3><p>${String(item.content).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c])).replace(/\n/g, '<br>')}</p><small>${dateHtml(item.published_at || item.starts_at)}</small></article>`).join('') : `<p>${h("announcements.empty")}</p>`;
        if (open) markAnnouncementsRead(items);
        return { items, unread: unread.length };
      } catch { bindText(content, () => t("errors.announcementsRetry")); return []; }
    };
    announcementButton.addEventListener('click', async () => {
      announcementTrigger = announcementButton;
      await loadAnnouncements(true);
      document.getElementById('announcementClose').focus();
    });
    document.getElementById('announcementClose').addEventListener('click', closeAnnouncements);
    announcementBackdrop.addEventListener('click', event => { if (event.target === announcementBackdrop) closeAnnouncements(); });
    loadAnnouncements().then(result => { if (result?.unread) showToast(() => t("announcements.new")); });
    let creditHistoryCursors = [null], creditHistoryPageIndex = 0, creditHistoryNextCursor = null;
    let creditHistoryLoading = false, creditHistoryVersion = 0;
    let creditHistoryAppliedRange = creditHistoryDateRange('today');
    const creditHistoryContent = document.getElementById('creditHistoryContent');
    const creditHistoryMarkup = `<p class="credit-history-note">${h("billing.note")}</p><div class="credit-history-filters"><div id="creditHistoryDateFilter"></div></div><p class="form-error hidden" id="creditHistoryDateError" role="alert"></p><div class="credit-history-table-wrap" tabindex="0" role="region" ${attrMessage("billing.tableLabel", "aria-label", {})}><table class="credit-history-table"><thead><tr><th>${h("common.time")}</th><th>${h("common.type")}</th><th>${h("credits.unit")}</th><th>${h("billing.images")}</th><th>${h("billing.size")}</th><th>${h("billing.description")}</th></tr></thead><tbody></tbody></table></div><div class="credit-history-pagination"><button class="action-btn" type="button" data-history-prev disabled>${h("common.previousPage")}</button><span data-history-page aria-live="polite">${h("billing.firstPage")}</span><button class="action-btn" type="button" data-history-next disabled>${h("common.nextPage")}</button></div><p class="form-error hidden" data-history-error role="status" aria-live="polite"><span data-history-error-copy></span><button class="action-btn" type="button" data-history-retry>${h("common.retry")}</button></p>`;
    let creditHistoryDatePicker, creditHistoryLocaleOff;
    const mountCreditHistoryDatePicker = () => {
      const host = creditHistoryContent.querySelector('#creditHistoryDateFilter');
      if (!host || host.shadowRoot) return;
      const initialToday = (() => { const date = new Date(); return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`; })();
      creditHistoryDatePicker = mountDateRangePicker(host, {
        mode: 'date-range', locale: getLocale().startsWith('en') ? 'en' : 'zh', presets: ['today', '7d', '30d', 'all'], requireCompleteRange: true,
        from: initialToday, to: initialToday, defaultToday: true,
        onApply: range => {
          const applied = range.from || range.to
            ? creditHistoryDateRange('custom', range.from, range.to)
            : creditHistoryDateRange('all');
          if (!applied) {
            const error = creditHistoryContent.querySelector('#creditHistoryDateError');
            bindText(error, () => t("errors.invalidDateRange")); error.classList.remove('hidden'); return;
          }
          creditHistoryAppliedRange = applied;
          creditHistoryCursors = [null]; creditHistoryPageIndex = 0; creditHistoryNextCursor = null; creditHistoryVersion += 1; creditHistoryLoading = false;
          creditHistoryContent.querySelector('#creditHistoryDateError')?.classList.add('hidden');
          void loadCreditHistory();
        }
      });
      creditHistoryLocaleOff?.();
      creditHistoryLocaleOff = onLocaleChange(locale => creditHistoryDatePicker?.setLocale(locale.startsWith('en') ? 'en' : 'zh'), lifecycle.signal);
    };
    const creditHistoryEscape = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
    const loadCreditHistory = async () => {
      if (creditHistoryLoading) return;
      const version = creditHistoryVersion, token = state.authToken;
      creditHistoryLoading = true;
      const previousButton = creditHistoryContent.querySelector('[data-history-prev]'), nextButton = creditHistoryContent.querySelector('[data-history-next]');
      const requestError = creditHistoryContent.querySelector('[data-history-error]');
      const body = creditHistoryContent.querySelector('tbody');
      if (previousButton) previousButton.disabled = true;
      if (nextButton) nextButton.disabled = true;
      if (requestError) requestError.classList.add('hidden');
      if (!body) bindText(creditHistoryContent, () => t("common.loading"));
      else { body.innerHTML = `<tr><td class="credit-history-empty" colspan="6">${h("billing.loadingRecords")}</td></tr>`; creditHistoryContent.setAttribute('aria-busy', 'true'); }
      bindText(creditHistoryContent.querySelector('[data-history-page]'), () => t("billing.pageLoading", {p0: creditHistoryPageIndex + 1}));
      try {
        const query = new URLSearchParams({ limit: '30' });
        const cursor = creditHistoryCursors[creditHistoryPageIndex]; if (cursor) query.set('cursor', cursor);
        creditHistoryNextCursor = null;
        const dateRange = creditHistoryAppliedRange;
        if (dateRange.from) query.set('from', dateRange.from);
        if (dateRange.to) query.set('to', dateRange.to);
        const response = await fetch(`/api/user/credits/history/page?${query}`, { cache: 'no-store', headers: { Authorization: `Bearer ${token}` } });
        if (!response.ok) { if (response.status === 401) void validateStoredSession(); throw new UiError("errors.recordsLoadShort"); }
        const page = await response.json(); if (version !== creditHistoryVersion || token !== state.authToken) return;
        if (!body) { creditHistoryContent.innerHTML = creditHistoryMarkup; mountCreditHistoryDatePicker(); }
        const rows = page.items.map(item => {
          const labels={recharge:'billing.recharge',adjustment:'billing.adjustment',reserve:'billing.reserve',charge:'billing.charge',release:'billing.release',refund:'billing.refund',refund_hold:'billing.refundHold',refund_release:'billing.refundRelease',payment_refund:'billing.paymentRefund'};
          const sign = ['charge','reserve','refund_hold'].includes(item.type) ? '−' : ['recharge','release','refund_release'].includes(item.type) ? '+' : '';
          const prompt = item.prompt || '';
          return `<tr><td>${dateHtml(item.created_at)}</td><td>${labels[item.type]?h(labels[item.type]):creditHistoryEscape(item.type)}</td><td>${sign}${creditHistoryEscape(item.points)}</td><td>${item.image_count ? h("generation.imagesCount", {p0: Number(item.image_count)}) : '—'}</td><td>${creditHistoryEscape(creditHistorySize(item))}</td><td><span class="credit-history-prompt" aria-label="${prompt ? t("billing.descriptionLabel", {p0: creditHistoryEscape(prompt)}) : t("billing.noDescription")}">${ledgerDescription(item)}</span></td></tr>`;
        });
        const resultBody = creditHistoryContent.querySelector('tbody');
        resultBody.innerHTML = rows.length ? rows.join('') : `<tr><td class="credit-history-empty" colspan="6">${h("billing.noMatchingRecords")}</td></tr>`;
        creditHistoryNextCursor = page.nextCursor;
        creditHistoryCursors[creditHistoryPageIndex + 1] = creditHistoryNextCursor;
        bindText(creditHistoryContent.querySelector('[data-history-page]'), () => t("billing.pageCount", {p0: creditHistoryPageIndex + 1, p1: page.items.length}));
        creditHistoryContent.querySelector('[data-history-prev]').disabled = creditHistoryLoading || creditHistoryPageIndex === 0;
        creditHistoryContent.querySelector('[data-history-next]').disabled = creditHistoryLoading || !creditHistoryNextCursor;
      } catch {
        if (version !== creditHistoryVersion || token !== state.authToken) return;
        if (body) body.innerHTML = `<tr><td class="credit-history-empty" colspan="6">${h("errors.recordsRetry")}</td></tr>`;
        bindText(creditHistoryContent.querySelector('[data-history-page]'), () => t("billing.pageFailed", {p0: creditHistoryPageIndex + 1}));
        if (requestError) { bindText(requestError.querySelector('[data-history-error-copy]'), () => t("errors.recordsLoad")); requestError.classList.remove('hidden'); }
      } finally {
        if (version === creditHistoryVersion) {
          creditHistoryLoading = false; creditHistoryContent.setAttribute('aria-busy', 'false');
          if (creditHistoryContent.querySelector('tbody')) {
            creditHistoryContent.querySelector('[data-history-prev]').disabled = creditHistoryPageIndex === 0;
            creditHistoryContent.querySelector('[data-history-next]').disabled = !creditHistoryNextCursor;
          }
        }
      }
    };
    creditHistoryContent.addEventListener('click', event => {
      if (event.target.closest('[data-history-prev]') && creditHistoryPageIndex > 0 && !creditHistoryLoading) { creditHistoryPageIndex -= 1; void loadCreditHistory(); }
      if (event.target.closest('[data-history-next]') && creditHistoryNextCursor && !creditHistoryLoading) { creditHistoryPageIndex += 1; void loadCreditHistory(); }
      if (event.target.closest('[data-history-retry]')) void loadCreditHistory();
    });
    creditHistoryButton.addEventListener('click', () => {
      if (!state.loggedIn) return route('profile');
      creditHistoryTrigger = creditHistoryButton; creditHistoryVersion += 1; creditHistoryLoading = false;
      creditHistoryCursors = [null]; creditHistoryPageIndex = 0; creditHistoryNextCursor = null; creditHistoryAppliedRange = creditHistoryDateRange('today');
      document.getElementById('accountMenu').classList.add('hidden'); creditHistoryBackdrop.classList.remove('hidden');
      document.getElementById('creditHistoryClose').focus(); creditHistoryDatePicker?.destroy(); creditHistoryContent.innerHTML = creditHistoryMarkup; mountCreditHistoryDatePicker(); void loadCreditHistory();
    });
    const redeemBackdrop = document.getElementById('redeemBackdrop');
    const redeemButton = document.getElementById('redeemButton');
    const closeRedeem = () => { redeemBackdrop.classList.add('hidden'); redeemButton.focus(); };
    redeemButton.addEventListener('click', () => {
      if (!state.loggedIn) return route('login', { skipAuth: true });
      document.getElementById('accountMenu').classList.add('hidden');
      redeemBackdrop.classList.remove('hidden');
      document.getElementById('redeemError').textContent = '';
      document.getElementById('redeemCode').value = '';
      document.getElementById('redeemCode').focus();
    });
    document.getElementById('redeemClose').addEventListener('click', closeRedeem);
    redeemBackdrop.addEventListener('click', event => { if (event.target === redeemBackdrop) closeRedeem(); });
    document.getElementById('redeemForm').addEventListener('submit', async event => {
      event.preventDefault();
      if (!state.loggedIn) return route('login', { skipAuth: true });
      const code = document.getElementById('redeemCode').value.trim();
      const error = document.getElementById('redeemError'); const submit = document.getElementById('redeemSubmit');
      if (!code) { bindText(error, () => t("errors.codeRequired")); return; }
      submit.disabled = true; bindText(error, () => t("payment.redeeming"));
      try {
        const response = await fetch('/api/user/entitlements/redeem', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${state.authToken}` }, body: JSON.stringify({ code }) });
        const result = await response.json().catch(() => null);
        if (!response.ok) throw apiError(result, response.status===401?'errors.sessionExpiredPeriod':'errors.invalidRedemption');
        await validateStoredSession();
        if (state.page === 'profile') await personalHome.refreshProfile();
        error.textContent = ''; closeRedeem(); showToast(() => t("payment.redeemedPoints", {p0: result?.points || 0}));
      } catch (failure) { bindText(error, () => failure instanceof Error ? errorText(failure) : t("errors.redemptionFailed")); }
      finally { submit.disabled = false; }
    });
    const profileBackdrop = document.getElementById('profileBackdrop');
    const profileButton = document.getElementById('profileMenuButton');
    const profileClose = document.getElementById('profileClose');
    const profileAvatar = document.getElementById('profileAvatar');
    let profileAvatarUrl = null, profileTrigger = null, profileRenderVersion = 0;
    const closeProfile = (restoreFocus = true) => {
      profileRenderVersion += 1; profileBackdrop.classList.add('hidden'); document.body.classList.remove('profile-dialog-open');
      if (profileAvatarUrl) { URL.revokeObjectURL(profileAvatarUrl); profileAvatarUrl = null; }
      document.getElementById('profilePasswordForm').reset(); document.getElementById('profilePasswordMessage').textContent = '';
      if (restoreFocus) (profileTrigger?.getClientRects().length ? profileTrigger : document.getElementById('accountMenuButton')).focus();
    };
    const renderProfile = async ({ preserveIdentity = false } = {}) => {
      const version = ++profileRenderVersion, token = state.authToken;
      const loading = document.getElementById('profileLoading'); const details = document.getElementById('profileDetails');
      loading.classList.remove('hidden'); bindText(loading, () => t("profile.loading")); details.classList.add('hidden');
      try {
        const response = await fetch('/api/user/auth/profile', { cache: 'no-store', headers: { Authorization: `Bearer ${token}` } });
        if (!response.ok) { if (response.status === 401) void validateStoredSession(); throw new UiError("errors.profileLoad"); }
        const profile = await response.json(); if (token !== state.authToken || version !== profileRenderVersion) return false;
        document.getElementById('profileEmail').textContent = profile.email || '—';
        bindText(document.getElementById('profileStatus'), () => profile.status === 'active' ? t("account.active") : profile.status);
        bindText(document.getElementById('profileCreatedAt'), () => profile.createdAt ? new Date(profile.createdAt).toLocaleDateString(getLocale()) : '—');
        if (!preserveIdentity) {
          document.getElementById('profileNickname').value = profile.nickname || '';
          document.getElementById('profileBiography').value = profile.biography || '';
          document.getElementById('profileIdentityMessage').textContent = '';
        }
        personalHome.setProfile(profile); updateQuota();
        profileAvatar.replaceChildren();
        if (profileAvatarUrl) { URL.revokeObjectURL(profileAvatarUrl); profileAvatarUrl = null; }
        if (profile.avatarAvailable) {
          const imageResponse = await fetch('/api/user/auth/profile/avatar', { cache: 'no-store', headers: { Authorization: `Bearer ${token}` } });
          if (imageResponse.ok) {
            const blob = await imageResponse.blob();
            if (token !== state.authToken || version !== profileRenderVersion) return false;
            profileAvatarUrl = URL.createObjectURL(blob); const image = document.createElement('img'); image.src = profileAvatarUrl; bindAttr(image, 'alt', () => t("profile.avatar")); profileAvatar.append(image);
          }
        }
        if (token !== state.authToken || version !== profileRenderVersion) return false;
        if (!profileAvatar.children.length) profileAvatar.innerHTML = '<i data-lucide="user-round" aria-hidden="true"></i>';
        document.getElementById('profileAvatarReset').classList.toggle('hidden', !profile.avatarAvailable);
        loading.classList.add('hidden'); details.classList.remove('hidden');
        if (window.lucide) lucide.createIcons(); return true;
      } catch {
        if (version === profileRenderVersion && token === state.authToken) bindText(loading, () => t("errors.profileRetry"));
        return false;
      }
    };
    const openProfile = async (trigger, section = 'identity') => {
      if (!state.loggedIn) return route('profile');
      profileTrigger = trigger; document.getElementById('accountMenu').classList.add('hidden');
      profileBackdrop.classList.remove('hidden'); document.body.classList.add('profile-dialog-open'); profileClose.focus();
      const loaded = await renderProfile();
      if (loaded && !profileBackdrop.classList.contains('hidden')) {
        const target = document.getElementById(section === 'avatar' ? 'profileAvatarChoose' : section === 'password' ? 'profileCurrentPassword' : 'profileNickname');
        target.focus(); target.scrollIntoView({ block: 'nearest' });
      }
    };
    personalHome = mountPersonalHome({ state, request: fetch, signal: lifecycle.signal, showToast,
      onEditProfile: openProfile, onUnauthorized: () => { void validateStoredSession(); },
      onOpenAuthor: authorId => { void openAuthorPage(authorId); },
      onOpenTask: async item => {
        route('generate');
        if (!historyReady || !serverTasks.has(item.taskId)) await restoreServerHistory();
        const task = serverTasks.get(item.taskId);
        if (!task?.sessionId || !sessionTimelines.has(task.sessionId)) { showToast(() => t("errors.taskUnavailable")); return; }
        loadSession(task.sessionId);
        document.querySelector(`#timeline [data-task-id="${item.taskId}"]`)?.scrollIntoView({ block: 'center' });
      }
    });
    publicAuthor = mountPublicAuthor({ request: fetch, signal: lifecycle.signal,
      onBack: () => route('inspiration', { skipAuth: true }),
      getAuthToken: key => key === 'userId' ? state.userId : state.authToken,
      onRequireLogin: () => route('login', { skipAuth: true }),
      onOpenWork: (index, collection, authorId) => openDetail(index, collection, authorId)
    });
    profileButton.addEventListener('click', () => route('profile'));
    profileClose.addEventListener('click', () => closeProfile());
    profileBackdrop.addEventListener('click', event => { if (event.target === profileBackdrop) closeProfile(); });
    document.getElementById('profileIdentityForm').addEventListener('submit', async event => {
      event.preventDefault(); const message = document.getElementById('profileIdentityMessage'), submit = document.getElementById('profileIdentitySubmit');
      const nickname = document.getElementById('profileNickname').value.trim(), biography = document.getElementById('profileBiography').value.trim();
      message.dataset.success = 'false';
      if ([...nickname].length < 2 || [...nickname].length > 24 || [...biography].length > 120) { bindText(message, () => t("errors.identityLength")); return; }
      const token = state.authToken; submit.disabled = true; bindText(message, () => t("common.saving"));
      try {
        const response = await fetch('/api/user/auth/profile/identity', { method: 'PATCH', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }, body: JSON.stringify({ nickname, biography }) });
        const result = await response.json().catch(() => null);
        if (token !== state.authToken) return;
        if (!response.ok) { if (response.status === 401) void validateStoredSession(); throw apiError(result, "errors.profileSave"); }
        personalHome.setProfile(result); updateQuota();
        document.getElementById('profileNickname').value = result.nickname; document.getElementById('profileBiography').value = result.biography;
        bindText(message, () => t("profile.saved")); message.dataset.success = 'true';
      } catch (failure) { if (token === state.authToken) bindText(message, () => failure instanceof Error ? errorText(failure) : t("errors.profileSave")); }
      finally { submit.disabled = false; }
    });
    document.getElementById('profileAvatarChoose').addEventListener('click', () => document.getElementById('profileAvatarInput').click());
    document.getElementById('profileAvatarInput').addEventListener('change', async event => {
      const file = event.target.files?.[0]; if (!file) return;
      if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 5 * 1024 * 1024) { showToast(() => t("errors.avatarFile")); event.target.value = ''; return; }
      const token = state.authToken; const button = document.getElementById('profileAvatarChoose'); button.disabled = true; bindText(button, () => t("profile.uploading"));
      try {
        const form = new FormData(); form.append('file', file); const response = await fetch('/api/user/auth/profile/avatar', { method: 'POST', headers: { Authorization: `Bearer ${token}` }, body: form });
        if (token !== state.authToken) return;
        if (!response.ok) throw new UiError("errors.avatarUpload");
        showToast(() => t("profile.avatarUpdated")); await renderProfile({ preserveIdentity: true });
      } catch (error) { if (token === state.authToken) showToast(() => error instanceof Error ? errorText(error) : t("errors.avatarUploadShort")); }
      finally { button.disabled = false; button.innerHTML = `<i data-lucide="image-plus" aria-hidden="true"></i>${h("profile.changeAvatar")}`; if (window.lucide) lucide.createIcons(); event.target.value = ''; }
    });
    document.getElementById('profileAvatarReset').addEventListener('click', async () => {
      const button = document.getElementById('profileAvatarReset'), token = state.authToken; button.disabled = true;
      try {
        const response = await fetch('/api/user/auth/profile/avatar', { method: 'DELETE', headers: { Authorization: `Bearer ${token}` } });
        if (token !== state.authToken) return; if (!response.ok) throw new UiError("errors.avatarReset");
        await renderProfile({ preserveIdentity: true }); showToast(() => t("profile.avatarReset"));
      } catch { if (token === state.authToken) showToast(() => t("errors.avatarResetRetry")); }
      finally { button.disabled = false; }
    });
    document.getElementById('profilePasswordForm').addEventListener('submit', async event => {
      event.preventDefault(); const message = document.getElementById('profilePasswordMessage'); const submit = document.getElementById('profilePasswordSubmit');
      const currentPassword = document.getElementById('profileCurrentPassword').value; const newPassword = document.getElementById('profileNewPassword').value; const confirmation = document.getElementById('profileConfirmPassword').value;
      if (!currentPassword || newPassword.length < 8 || newPassword.length > 72) { bindText(message, () => t("errors.passwordLength")); return; }
      if (newPassword !== confirmation) { bindText(message, () => t("errors.passwordMismatch")); return; }
      const token = state.authToken; submit.disabled = true; bindText(message, () => t("common.updating"));
      try {
        const response = await fetch('/api/user/auth/profile/password', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }, body: JSON.stringify({ currentPassword, newPassword }) });
        if (token !== state.authToken) return;
        if (!response.ok) { const error = await response.json().catch(() => null); throw apiError(error, "errors.passwordUpdate"); }
        bindText(message, () => t("auth.passwordUpdated")); setTimeout(() => { if (token === state.authToken) document.getElementById('accountAction').click(); }, 900);
      } catch (error) { if (token === state.authToken) bindText(message, () => error instanceof Error ? errorText(error) : t("errors.passwordUpdateRetry")); }
      finally { submit.disabled = false; }
    });
    document.getElementById('watermarkSwitch').addEventListener('change', event => showToast(() => event.target.checked ? t("account.watermarkEnabled") : t("account.watermarkDisabled")));
    document.getElementById('accountAction').addEventListener('click', async () => {
      if (!state.loggedIn) return route('login', { skipAuth: true });
      try {
        await fetch('/api/user/auth/logout', {
          method: 'POST',
          headers: { Authorization: `Bearer ${state.authToken}` }
        });
      } catch (error) { /* Local session is cleared even when the service is unavailable. */ }
      closeProfile(false); document.getElementById('profileIdentityForm').reset();
      state.loggedIn = false;
      state.authToken = '';
      clearGenerationHistory();
      syncAccountState();
      route('inspiration', { skipAuth: true });
      showToast(() => t("auth.signedOut"));
    });
    document.getElementById('loginClose').addEventListener('click', () => route(state.previousPage === 'login' ? 'inspiration' : state.previousPage, { skipAuth: true }));
    const loginModeButton = document.getElementById('loginModeButton');
    const registerModeButton = document.getElementById('registerModeButton');
    const registrationFields = document.querySelectorAll('#loginForm .register-only');
    const sendVerificationButton = document.getElementById('sendVerificationButton');
    const agreement = document.getElementById('agreement');
    let verificationCountdown = 0;
    function setAuthMode(mode) {
      state.authMode = mode;
      const registering = mode === 'register';
      loginModeButton.classList.toggle('active', !registering);
      registerModeButton.classList.toggle('active', registering);
      loginModeButton.setAttribute('aria-selected', String(!registering));
      registerModeButton.setAttribute('aria-selected', String(registering));
      registrationFields.forEach(field => field.classList.toggle('hidden', !registering));
      agreement.disabled = !registering;
      agreement.checked = false;
      bindText(document.getElementById('loginTitle'), () => registering ? t("auth.registerTitle") : t("auth.loginTitle"));
      bindText(document.getElementById('loginSubtitle'), () => registering ? t("auth.registerCopy") : t("auth.loginCopy"));
      bindText(document.getElementById('usernameLabel'), () => registering ? t("auth.email") : t("auth.emailOrAccount"));
      bindText(document.getElementById('passwordLabel'), () => registering ? t("auth.setPassword") : t("auth.password"));
      bindText(document.getElementById('loginSubmit'), () => registering ? t("auth.register") : t("auth.loginContinue"));
      document.getElementById('usernameInput').value = '';
      document.getElementById('passwordInput').value = '';
      document.getElementById('loginError').textContent = '';
    }
    loginModeButton.addEventListener('click', () => setAuthMode('login'));
    registerModeButton.addEventListener('click', () => setAuthMode('register'));
    sendVerificationButton.addEventListener('click', async () => {
      const email = document.getElementById('usernameInput').value.trim();
      const error = document.getElementById('loginError');
      if (!email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) { bindText(error, () => t("errors.emailInvalid")); return; }
      if (verificationCountdown > 0) return;
      sendVerificationButton.disabled = true;
      bindText(error, () => t("auth.sendingCode"));
      try {
        const response = await fetch('/api/user/auth/verification-codes', {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email })
        });
        const result = response.status === 204 ? {} : await response.json();
        if (!response.ok) throw apiError(result, "errors.verificationSend");
        bindText(error, () => t("auth.codeSent"));
        verificationCountdown = 60;
        const tick = () => {
          if (verificationCountdown <= 0) { sendVerificationButton.disabled = false; bindText(sendVerificationButton, () => t("auth.resendCode")); return; }
          sendVerificationButton.textContent = `${verificationCountdown}s`;
          verificationCountdown -= 1;
          setTimeout(tick, 1000);
        };
        tick();
      } catch (failure) {
        sendVerificationButton.disabled = false;
        bindText(error, () => failure instanceof Error ? errorText(failure) : t("errors.verificationSend"));
      }
    });
    document.getElementById('loginForm').addEventListener('submit', async event => {
      event.preventDefault();
      const error = document.getElementById('loginError');
      const username = document.getElementById('usernameInput').value.trim();
      const password = document.getElementById('passwordInput').value;
      const registering = state.authMode === 'register';
      const verificationCode = document.getElementById('verificationCodeInput').value.trim();
      if (!username) { bindText(error, () => registering ? t("errors.emailRequired") : t("errors.accountRequired")); return; }
      if (registering && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(username)) { bindText(error, () => t('errors.emailInvalid')); return; }
      if (registering && !/^\d{6}$/.test(verificationCode)) { bindText(error, () => t("errors.verificationRequired")); return; }
      if (!password || (registering && (password.length < 8 || password.length > 72))) { bindText(error, () => t("errors.passwordLength")); return; }
      if (registering && !agreement.checked) { bindText(error, () => t("errors.agreementRequired")); return; }
      bindText(error, () => registering ? t("auth.creatingAccount") : t("auth.signingIn"));
      let loginResult;
      try {
        const response = await fetch(registering ? '/api/user/auth/register' : '/api/user/auth/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(registering
            ? { email: username, password, verificationCode, agreementAccepted: agreement.checked }
            : { username, password })
        });
        loginResult = await response.json();
        if (!response.ok) throw apiError(loginResult, registering ? "errors.registerFailed" : "errors.invalidCredentials");
      } catch (loginFailure) {
        bindText(error, () => loginFailure instanceof Error ? errorText(loginFailure) : t("errors.loginUnavailable"));
        return;
      }
      clearGenerationHistory();
      state.authToken = loginResult.token;
      state.userId = loginResult.userId;
      sessionsStorageKey = `dream-space-generation-sessions:${loginResult.userId}`;
      state.loggedIn = true;
      state.creditsRemaining = loginResult.creditsRemaining;
      state.creditsTotal = loginResult.creditsTotal;
      error.textContent = '';
      syncAccountState();
      await restoreSessions();
      await restoreServerHistory();
      const intent = state.pendingIntent;
      state.pendingIntent = null;
      if (intent?.type === 'transfer') {
        route('generate', { skipAuth: true });
        if (intent.withReference && intent.referenceUrl) void importPublicReference(intent.referenceUrl);
        if (intent.usedDefaults) showToast(() => t('generation.useDefaults'));
        else if (!intent.withReference) showToast(() => t("auth.draftRestored"));
      }
      else if (intent?.type === 'route') route(intent.page, { skipAuth: true });
      else if (intent?.type === 'download') {
        route('detail', { skipAuth: true });
        downloadCurrentArtwork();
      }
      else { route(state.previousPage === 'login' ? 'inspiration' : state.previousPage, { skipAuth: true }); showToast(() => registering ? t("auth.registered") : t("auth.signedIn")); }
    });
    document.getElementById('timeline').addEventListener('click', event => {
      const starter = event.target.closest('.starter-prompt');
      if (starter) {
        const item = starterPrompts[Number(starter.dataset.starterIndex)];
        const prompt = t(item.key);
        state.draft.prompt = prompt;
        applyDraft();
        document.getElementById('generatePrompt').focus();
        return;
      }
      const downloadButton = event.target.closest('.result-download');
      if (downloadButton) {
        downloadGeneratedImage(downloadButton.dataset.source);
        return;
      }
      const previewButton = event.target.closest('.result-preview');
      if (previewButton) {
        openImagePreview(previewButton.dataset.source, previewButton.querySelector('img')?.alt || 'Dream Space', previewButton);
        return;
      }
      if (!event.target.closest('.rerun') && !event.target.closest('.task-actions .action-btn:first-child')) return;
      const task = event.target.closest('.task');
      const prompt = task?.querySelector('.task-prompt')?.textContent?.split(/通用模型|写实模型|动漫模型/)[0]?.trim() || '';
      state.draft.prompt = prompt;
      applyDraft();
      document.getElementById('generatePrompt').focus();
      showToast(() => t("generation.promptRestored"));
    });
    document.getElementById('imagePreviewDownload').addEventListener('click', event => downloadGeneratedImage(event.currentTarget.dataset.source));
    document.getElementById('imagePreviewClose').addEventListener('click', closeImagePreview);
    document.getElementById('imagePreviewBackdrop').addEventListener('click', event => { if (event.target === event.currentTarget) closeImagePreview(); });
    function beginSessionRename(row) {
      const button = row.querySelector('.session-item');
      if (!button) return;
      const originalName = button.textContent.trim();
      const input = document.createElement('input');
      input.className = 'session-name-input';
      input.value = originalName;
      bindAttr(input, 'aria-label', () => t("generation.renameConversation"));
      button.replaceWith(input);
      input.focus();
      input.select();
      let finished = false;
      const finish = async save => {
        if (finished) return;
        finished = true;
        const nextName = save && input.value.trim() ? input.value.trim().slice(0, 40) : originalName;
        if (save && nextName !== originalName) {
          try {
            const response = await fetch(`/api/user/generation/sessions/${row.dataset.sessionId}`, { method:'PATCH', headers:{ Authorization:`Bearer ${state.authToken}`, 'Content-Type':'application/json' }, body:JSON.stringify({name:nextName}) });
            if (!response.ok) throw new UiError("errors.rename");
          } catch { showToast(() => t("errors.renameRetry")); finished = false; return; }
        }
        const nextButton = document.createElement('button');
        nextButton.className = 'session-item';
        nextButton.type = 'button';
        nextButton.textContent = nextName;
        input.replaceWith(nextButton);
        const english = document.documentElement.lang === 'en';
        bindAttr(row.querySelector('.session-rename'), 'aria-label', () => `${t("common.rename")} ${nextName}`);
        bindAttr(row.querySelector('.session-delete'), 'aria-label', () => `${t("common.delete")} ${nextName}`);
        persistSessions();
      };
      input.addEventListener('keydown', event => {
        if (event.key === 'Enter') { event.preventDefault(); finish(true); }
        if (event.key === 'Escape') { event.preventDefault(); finish(false); }
      });
      input.addEventListener('blur', () => finish(true));
    }
    document.querySelector('.session-sidebar').addEventListener('click', async event => {
      const deleteButton = event.target.closest('.session-delete');
      const renameButton = event.target.closest('.session-rename');
      const row = event.target.closest('.session-row');
      if (!row) return;
      if (renameButton) {
        beginSessionRename(row);
        return;
      }
      if (deleteButton) {
        if (deleteButton.disabled) return;
        if (!confirm(t("common.confirmDelete"))) return;
        if (row.classList.contains('active')) persistCurrentSession();
        const wasActive = row.classList.contains('active');
        const deletedSessionId = row.dataset.sessionId;
        const timeline = sessionTimelines.get(deletedSessionId) || '';
        const taskIds = [...timeline.matchAll(/data-task-id="([^"]+)"/g)].map(match => match[1]).filter(id => !id.startsWith('pending-'));
        try {
          deleteButton.disabled = true;
          const response = await fetch(`/api/user/generation/sessions/${deletedSessionId}`, { method:'DELETE', headers:{Authorization:`Bearer ${state.authToken}`} });
          const failed = !response.ok && response.status !== 404 ? response : null;
          if (failed) throw new UiError(failed.status === 401 ? 'errors.deleteSessionExpired' : 'errors.deleteHttp', {p0: failed.status});
        } catch (error) {
          showToast(() => error.messageKey ? errorText(error) : t("errors.deleteConnection"));
          deleteButton.disabled = false;
          return;
        }
        taskIds.forEach(id => { clearTimeout(taskPolls.get(id)); taskPolls.delete(id); });
        sessionTimelines.delete(deletedSessionId);
        row.remove();
        persistSessions();
        if (wasActive) {
          state.currentSessionId = null;
          const fallback = document.querySelector('.session-row');
          if (fallback) {
            loadSession(fallback.dataset.sessionId);
          } else {
            state.draft = newGenerationDraft();
            applyDraft();
            renderNewConversationState();
          }
        }
        return;
      }
      const button = event.target.closest('.session-item');
      if (!button) return;
      if (row.dataset.sessionId !== state.currentSessionId) loadSession(row.dataset.sessionId);
    });
    document.getElementById('timeline').addEventListener('click', async event => {
      const button = event.target.closest('[data-task-action]');
      if (!button || button.disabled) return;
      const article = button.closest('[data-task-id]');
      const task = serverTasks.get(article.dataset.taskId);
      if (!task) return;
      if (button.dataset.taskAction === 'edit') {
        changeDraftContext();
        state.draft = draftFromTask(task);
        applyDraft();
        document.getElementById('generatePrompt').focus();
        updateComposerState(true);
        return;
      }
      if (button.dataset.taskAction === 'retry') {
        button.disabled = true;
        try { await submitGeneration(task); } finally { button.disabled = false; }
        return;
      }
      if (button.dataset.taskAction === 'privacy') {
        const makePrivate = !task.privateContent;
        if (!confirm(makePrivate
          ? t("generation.confirmPrivate")
          : t("generation.confirmUnprivate"))) return;
        button.disabled = true;
        const token = state.authToken;
        try {
          const response = await fetch(`/api/user/generation/tasks/${task.id}/privacy`, {
            method:'PATCH', headers:{Authorization:`Bearer ${token}`,'Content-Type':'application/json'},
            body:JSON.stringify({privateContent:makePrivate})
          });
          const result = await response.json();
          if (!response.ok) throw apiError(result, "errors.privacyUpdate");
          if (token !== state.authToken) return;
          serverTasks.set(task.id,result);
          const host = state.currentSessionId === task.sessionId ? document.getElementById('timeline') : document.createElement('div');
          if (state.currentSessionId !== task.sessionId) host.innerHTML = sessionTimelines.get(task.sessionId) || '';
          const current = host.querySelector(`[data-task-id="${task.id}"]`);
          if (current) updateTaskStatus(result,current);
          sessionTimelines.set(task.sessionId,host.innerHTML); persistSessions();
          if (state.draft.sourceTaskId === task.id && makePrivate) { state.draft.privateContent = true; applyDraft(); }
          if (state.currentSessionId === task.sessionId) current?.querySelector('[data-task-action="privacy"]')?.focus();
          showToast(() => makePrivate ? t("generation.madePrivate") : t("generation.removedPrivacy"));
        } catch(error) { showToast(() => error instanceof Error ? errorText(error) : t("errors.privacyUpdate")); button.disabled=false; }
        return;
      }
      if (!confirm(t("common.confirmDelete"))) return;
      button.disabled = true;
      const token = state.authToken;
      try {
        const response = await fetch(`/api/user/generation/tasks/${task.id}`, { method:'DELETE', headers:{Authorization:`Bearer ${token}`} });
        if (!response.ok && response.status !== 404) throw new UiError("errors.taskDelete");
        if (token !== state.authToken) return;
        clearTimeout(taskPolls.get(task.id)); taskPolls.delete(task.id); serverTasks.delete(task.id);
        const host = state.currentSessionId === task.sessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== task.sessionId) host.innerHTML = sessionTimelines.get(task.sessionId) || '';
        host.querySelector(`[data-task-id="${task.id}"]`)?.remove();
        addDateHeadings(host);
        sessionTimelines.set(task.sessionId,host.innerHTML); persistSessions();
      } catch (error) { showToast(() => error instanceof Error ? errorText(error) : t("errors.delete")); button.disabled = false; }
    });
    listenDocument('keydown', event => {
      if (event.key === 'Escape' && !document.getElementById('imagePreviewBackdrop').classList.contains('hidden')) { closeImagePreview(); return; }
      if (event.key === 'Escape' && !announcementBackdrop.classList.contains('hidden')) { closeAnnouncements(); return; }
      if (event.key === 'Escape' && !creditHistoryBackdrop.classList.contains('hidden')) { closeCreditHistory(); return; }
      if (event.key === 'Escape' && !redeemBackdrop.classList.contains('hidden')) { closeRedeem(); return; }
      if (event.key === 'Escape' && !profileBackdrop.classList.contains('hidden')) { closeProfile(); return; }
      if(event.key==='Escape'&&!document.getElementById('rechargeRedeemBackdrop').classList.contains('hidden')){closeRechargeRedeem();return;}
      const accountDialog = [profileBackdrop, creditHistoryBackdrop, redeemBackdrop,document.getElementById('rechargeRedeemBackdrop')].find(dialog => !dialog.classList.contains('hidden'));
      if (event.key === 'Tab' && accountDialog) {
        const focusable = [...accountDialog.querySelectorAll('button:not(:disabled), input:not(:disabled), textarea:not(:disabled)')].filter(node => !node.closest('.hidden'));
        if (focusable.length) {
          const first = focusable[0]; const last = focusable[focusable.length - 1];
          if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
          else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
        }
      }
      if (event.key === 'Escape' && !legalBackdrop.classList.contains('hidden')) { closeLegal(); return; }
      if (state.page !== 'detail' || event.defaultPrevented || event.target.closest?.('#generateComposer, .parameter-menu')) return;
      if (event.key === 'Escape') closePublicDetail();
      if (event.key === 'ArrowUp' && state.selected > 0) openDetail(state.selected - 1);
      if (event.key === 'ArrowDown' && state.selected < detailArtworks.length - 1) openDetail(state.selected + 1);
    });

    renderMasonry();
    loadInspirationFeed();
    renderSearchHistory();
    applyDraft();
    renderNewConversationState();
    syncAccountState();
    const initialHash=location.hash.slice(1);
    const returnedOrder=paymentReturnOrder(location.hash,location.search);
    if(returnedOrder)sessionStorage.setItem('dreamspace.payment.return',returnedOrder);
    const paypalReturned=paypalReturnContext(location.hash,location.search);
    if(paypalReturned)sessionStorage.setItem('dreamspace.payment.paypal-return',JSON.stringify(paypalReturned));
    const initialPage=/^recharge(?:\/(?:success|cancel))?(?:\?.*)?$/.test(initialHash)?'recharge':initialHash;
    sessionIdentityReady = validateStoredSession();
    sessionIdentityReady.then(async valid => {
      if (valid) { await restoreSessions(); await restoreServerHistory(); }
      if (location.hash.slice(1) !== initialHash) return;
      if (initialPage === 'generate') route('generate');
      else if (initialPage === 'profile') route('profile');
      else if (['recharge','redeem','billing'].includes(initialPage)) route(initialPage);
      else if (authorRouteId(initialPage)) await openAuthorPage(authorRouteId(initialPage));
      else if (initialPage === 'login') route('login', { skipAuth: true });
    });
    window.addEventListener('hashchange', () => {
      const hash=location.hash.slice(1), page=/^recharge(?:\/(?:success|cancel))?(?:\?.*)?$/.test(hash)?'recharge':hash, authorId = authorRouteId(page);
      if (authorId) { if (state.page !== 'author' || authorId !== currentAuthorId) void openAuthorPage(authorId); return; }
      if (pages[page] && page !== state.page && (['profile','recharge','redeem','billing'].includes(page) || ['profile','recharge','redeem','billing'].includes(state.page) || state.page === 'author' || page === 'detail')) route(page);
    }, { signal: lifecycle.signal });
    onLocaleChange(() => {
      applyThemePreference(themePreference); syncAccountState(); updateGenerationFilterLabels(); renderParameterOptions();
      renderMasonry(); renderSearchHistory(); setMotivation(getLocale()); addDateHeadings(document.getElementById('timeline'));
      bindText(document.getElementById('costLabel'), () => guestQuickDraft() ? t('generation.signInToEstimate') : estimatedCostLabel());
      bindText(document.getElementById('studioDate'),()=>formatDate(new Date(),{month:'short',day:'numeric',weekday:'short'}));
      for(const node of document.querySelectorAll('#timeline [data-task-id]')) { const task=serverTasks.get(node.dataset.taskId); if(task)updateTaskStatus(task,node); }
      if(window.lucide)lucide.createIcons();
    }, lifecycle.signal);
    updateComposerState();
    if (window.lucide) lucide.createIcons({ attrs: { width: 18, height: 18, 'stroke-width': 1.8 } });

  return () => {
    lifecycle.abort();
    upload.reset();
    for (const key of referencePreviewUrls.keys()) disposePreview(key);
    paymentUi.stopPolling();
    assetUrls.forEach(url => URL.revokeObjectURL(url));
    if (profileAvatarUrl) URL.revokeObjectURL(profileAvatarUrl);
    timers.forEach(id => window.clearTimeout(id));
    timers.clear();
  };
}
