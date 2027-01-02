import { mountVideoPlayer, clipTrigger } from './video-player.js';
import { isVideo, selectVideo, videoDraft, videoOrder, videoOptions, videoRatio, materialIssue } from './video-selection.js';
import { renderArtworkTags } from './artwork-tags.js';
import { artworkTitle, draftFromWork, workSettings, fileDescription, imageMime, imageExtension, downloadWork } from './work-image.js';
import { dateHtml, errorText, t, h, bindText, bindAttr, getLocale, onLocaleChange, refreshMessages, formatDate, displayValue, apiError, UiError } from './i18n.js';
import { createPaymentUi, paymentReturnOrder, paypalReturnContext } from './payment-ui.js';
import { mountRechargeRedeem } from './recharge-redeem.js';
import { mountProfileEmail } from './profile-email.js';
import { mountPersonalHome } from './personal-home.js';
import { mountPublicAuthor, authorRouteId, isOwnAuthor, escapePublicText, pixelDimensions } from './public-author.js';
import { createInspirationDiscovery } from './inspiration-discovery.js';
import { detailId, detailLogin, detailLoginHash, publicWorkLoader } from './inspiration-share.js';
import { invitationFromHash } from './rewards.js';
import { mountWechatLogin, wechatOutcome } from './wechat-login.js';
import { mountCreditHistory } from './credit-history.js';
import { accountSection, accountRoute, mountAccountCenter, mountAccountPicker } from './account-center.js';
import { mountDateRangePicker } from '../../../packages/ui/date-range-picker.js';
import { IMAGE_RATIOS, IMAGE_RESOLUTIONS, IMAGE_COUNTS, IMAGE_QUALITIES, IMAGE_FORMATS,
  newGenerationDraft, newGenerationId, draftFromTask } from './generation-parameters.js';
import { mountGenerationPicker } from './generation-picker.js';
import { mountModelPicker, modelName } from './model-picker.js';
import { modeFor, offeredChoices, fitsReference, referenceKeys, setReferences, reconcileSelection, settingsForModel, quoteInput, selectionKeys, promptUsage } from './generation-selection.js';
import { mountMobileWorkspace } from './mobile-workspace.js';
import { legacyGroups, tasksByConversation } from './conversation-history.js';
import * as submissionCard from './submission-card.js';
import { pastedImages } from './reference-image.js';
import { uploadStatus, referenceUploadHint } from './reference-upload.js';
import './reference-panel.css';
import { referenceBatch, totalBytes } from './reference-batch.js';
import { renderReferenceStrip, referencePanel } from './reference-panel.js';
import { addGenerationTag, generationTagIds, tagQueryAt } from './generation-tags.js';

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
export function mountUserInterface(conversations, slider, artworkShare, rewards, reader, materials, showEntrance, setEntranceAccount) {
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

    const filters = { category: 'recommended', query: '', tag: null };
    const authStorageKey = 'dream-space-user-token';
    let sessionsStorageKey = '';
    const initialAuthToken = (() => { try { return localStorage.getItem(authStorageKey) || ''; } catch (error) { return ''; } })();
    const initialToday = (() => { const date = new Date(); return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`; })();
    const state = { page: 'home', previousPage: 'home', selected: 0, loggedIn: false, authToken: initialAuthToken, userId: null, pendingIntent: null, currentSessionId: null, creditsRemaining: null, creditsTotal: null, frozenPoints: null, authMode: 'login', generationFilters: { query: '', time: 'all', timeFrom: '', timeTo: '', mode: 'all', operation: 'all' }, draft: newGenerationDraft() };
    const pages = { inspiration: document.getElementById('inspirationPage'), detail: document.getElementById('detailPage'), generate: document.getElementById('generatePage'), profile: document.getElementById('profilePage'), session: document.getElementById('sessionPage'), author: document.getElementById('authorPage'), login: document.getElementById('loginPage') };
    const protectedRoutes = new Set(['generate', 'profile', 'recharge', 'redeem', 'billing', 'orders']);
    let personalHome, publicAuthor, currentAuthorId = null, sessionIdentityReady = null;
    let detailArtworks = [], detailReturnAuthor = null;
    let sharedId = null, standaloneDetail = false, resumeFocus = null, checkingAction = null;
    const creationActions = ['makeSame', 'useReference'].map(id => document.getElementById(id));
    function clearActionCheck() {
      checkingAction = null;
      for (const button of creationActions) button.removeAttribute('aria-busy');
    }
    const shareButton = document.getElementById('shareArtwork');
    const sharedMessage = document.getElementById('sharedMessage');
    const sharedRetry = document.getElementById('sharedRetry');
    const detailLayout = document.querySelector('.detail-layout');
    const requestWork = publicWorkLoader((url, options) => window.fetch(url, options), (item, context) => {
      shareButton.removeAttribute('aria-busy');
      if (!item) return showDetailState('share.unavailable');
      if (context.share) {
        shareButton.focus({ preventScroll: true });
        void artworkShare.open(item.id);
        return;
      }
      const index = context.collection?.findIndex(work => work.id === item.id) ?? -1;
      const group = index >= 0 ? context.collection.slice() : [item];
      if (index >= 0) group[index] = item;
      openDetail(Math.max(0,index), group, context.author, context.standalone || index < 0);
      if (context.action === 'download') { void downloadCurrentArtwork(); return; }
      if (context.action) {
        const button = document.getElementById(context.action === 'reference' && item.mediaType!=='video' ? 'useReference' : 'makeSame');
        button.focus({ preventScroll: true });
        button.closest('.detail-actions').scrollIntoView({ block: 'nearest' });
      }
    }, context => {
      if (context.share) {
        shareButton.removeAttribute('aria-busy');
        showToast(() => t('errors.loadUnavailableShort'));
      } else showDetailState('errors.loadUnavailableShort', true);
    });
    function stopDetailVideo() {
      const player=document.getElementById('detailVideo');
      if (!player) return;
      player.onerror=null;
      player.pause();
      player.removeAttribute('src');
      player.load();
      player.remove();
    }
    function leaveSharedWork() {
      stopDetailVideo();
      clearActionCheck();
      requestWork.cancel();
      artworkShare.close();
      shareButton.removeAttribute('aria-busy');
      sharedId = resumeFocus = null;
    }
    function showDetailState(key, retry = false) {
      stopDetailVideo();
      requestWork.cancel();
      artworkShare.close();
      shareButton.removeAttribute('aria-busy');
      closeQuickComposer(false);
      detailArtworks = [];
      detailReturnAuthor = null;
      state.selected = 0;
      detailLayout.classList.add('hidden');
      const image = document.getElementById('detailImage');
      image.onerror = image.onload = null;
      image.removeAttribute('src');
      image.alt = '';
      for (const id of ['detailTitle','detailAuthor','detailPrompt','detailTags','detailSpecs','detailDate','detailFile','detailAvatar']) {
        document.getElementById(id).replaceChildren();
      }
      document.getElementById('sharedState').classList.remove('hidden');
      sharedRetry.classList.toggle('hidden', !retry);
      bindText(sharedMessage, () => t(key));
      sharedMessage.focus({ preventScroll: true });
    }
    function loadSharedWork(id, action = null) {
      const returning = detailArtworks[state.selected]?.id === id;
      const context = { action, collection: returning ? detailArtworks : null, author: returning ? detailReturnAuthor : null, standalone: !returning || standaloneDetail };
      leaveSharedWork();
      sharedId = id;
      resumeFocus = action;
      route('detail');
      showDetailState('common.loading');
      void requestWork.load(id, context);
    }
    shareButton.addEventListener('click', () => {
      const item = detailArtworks[state.selected];
      if (!item || shareButton.hasAttribute('aria-busy')) return;
      shareButton.setAttribute('aria-busy', 'true');
      void requestWork.load(item.id, { share: true });
    });
    sharedRetry.addEventListener('click', () => { if (sharedId) loadSharedWork(sharedId, resumeFocus); });
    document.getElementById('sharedBack').addEventListener('click', () => route('inspiration', { newSearch: true }));
    const toast = document.getElementById('toast');
    const sessionTimelines = new Map();
    const serverTasks = new Map();
    let historyReady = false, historyRequest = null;
    const taskPolls = new Map();
    const taskRequests = new Map();
    const clips=mountVideoPlayer(state,lifecycle.signal);
    const assetUrls = new Map();
    const assetTypes = new Map();
    const discovery = createInspirationDiscovery({
      signal: lifecycle.signal, onFeed: renderInspirationFeedState, onSuggestions: renderSearchTagSuggestions
    });

    async function socialRequest(url, options = {}) {
      if (!state.loggedIn || !state.authToken) {
        state.pendingIntent = { type: 'route', page: 'detail' };
        route('login');
        throw new UiError('errors.signInRequired');
      }
      const token = state.authToken;
      const response = await fetch(url, { ...options, cache: 'no-store', headers: { ...(options.headers || {}), Authorization: 'Bearer ' + token } });
      if (token !== state.authToken) throw new UiError('errors.sessionExpired');
      if (response.status === 401) { expireAccount(); throw new UiError("errors.sessionExpired"); }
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
      if (!state.loggedIn && state.authToken) {
        await sessionIdentityReady;
        if (state.page !== 'detail' || detailArtworks[state.selected] !== item || lifecycle.signal.aborted) return;
        follow.classList.toggle('hidden', !item.authorId || item.authorId === state.userId);
      }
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

    async function restoreInspiration(work) {
      const browsing = () => state.page === 'inspiration' && !lifecycle.signal.aborted;
      const index = await discovery.restore(filters, work.id, browsing);
      if (index < 0 || !browsing()) return;
      const card = document.getElementById('masonry').children[index];
      if (!card || discovery.feed.items[index]?.id !== work.id) return;
      card.focus({ preventScroll: true });
      card.scrollIntoView({ block: 'center', inline: 'nearest' });
    }

    function renderInspirationFeedState({ items, cursor, loading, failed }) {
      const grid = document.getElementById('masonry');
      grid.setAttribute('aria-busy', String(loading));
      if (!items.length) grid.replaceChildren();
      else if (items.length > grid.childElementCount) renderMasonry(grid.childElementCount);
      grid.classList.toggle('hidden', !items.length);
      const empty = !items.length && !loading && !failed;
      document.getElementById('emptyState').classList.toggle('hidden', !empty);
      if (empty) {
        const searching = Boolean(filters.query.trim() || filters.tag);
        const firstVisit = !searching && filters.category === 'recommended';
        bindText(document.getElementById('emptyTitle'), () => t(searching ? 'explore.noResults' : 'explore.emptyFeed'));
        bindText(document.getElementById('emptyCopy'), () => firstVisit ? '' : t(searching ? 'explore.noResultsHelp' : 'explore.categoryEmpty'));
        document.getElementById('resetSearch').classList.toggle('hidden', firstVisit);
      }
      const loadMore = document.getElementById('inspirationLoadMore');
      loadMore.classList.toggle('hidden', !cursor || failed);
      loadMore.disabled = loading;
      bindText(loadMore, () => t(loading && cursor ? 'common.loadingMore' : 'common.loadMore'));
      document.getElementById('inspirationLoading').classList.toggle('hidden', !loading || Boolean(cursor));
      document.getElementById('inspirationError').classList.toggle('hidden', !failed);
      document.getElementById('inspirationRetry').classList.toggle('hidden', !failed);
      document.getElementById('inspirationFeedEnd').classList.toggle('hidden', loading || failed || !items.length || Boolean(cursor));
    }
    function showToast(message) {
      bindText(toast, () => typeof message === 'function' ? message() : message);
      toast.classList.add('show');
      clearTimeout(showToast.timer);
      showToast.timer = setTimeout(() => toast.classList.remove('show'), 1800);
    }

    function updateQuota() {
      personalHome?.syncCredits();
    }

    function syncAccountState() {
      setEntranceAccount(state.loggedIn ? 'member' : state.authToken ? 'checking' : 'guest');
      personalHome.syncNavigation();
      updateQuota();
      if (state.loggedIn) void personalHome.refreshProfile();
    }

    function forgetAccount() {
      const token = state.authToken;
      state.authToken = '';
      sessionRevision += 1;
      state.userId = null;
      paymentReturn = null;
      document.getElementById('usernameInput').value = '';
      state.loggedIn = false;
      state.pendingIntent = null;
      try {
        if (localStorage.getItem(authStorageKey) === token) localStorage.removeItem(authStorageKey);
      } catch { /* The current tab can still sign out with storage disabled. */ }
      clearGenerationHistory();
      syncAccountState();
    }

    function expireAccount() {
      const current = state.page;
      forgetAccount();
      if (protectedRoutes.has(current)) route(current);
      else if (current === 'author') void publicAuthor.enter(currentAuthorId);
    }

    let sessionRevision = 0;
    async function validateStoredSession() {
      if (!state.authToken) return false;
      const token = state.authToken, revision = ++sessionRevision;
      const current = () => token === state.authToken && revision === sessionRevision && !lifecycle.signal.aborted;
      try {
        const response = await fetch('/api/user/auth/me', {
          cache: 'no-store', headers: { Authorization: 'Bearer ' + token }
        });
        if (!current()) return false;
        if (response.status === 401 || response.status === 403) {
          expireAccount();
          return false;
        }
        if (!response.ok) {
          showToast(() => t('errors.serviceSessionRetained'));
          return false;
        }
        const session = await response.json();
        if (!current() || !session.userId) return false;
        const restoring = !state.loggedIn;
        state.userId = session.userId;
        sessionsStorageKey = 'dream-space-generation-sessions:' + session.userId;
        state.loggedIn = true;
        state.creditsRemaining = session.creditsRemaining;
        state.creditsTotal = session.creditsTotal;
        state.frozenPoints = null;
        if (restoring) syncAccountState();
        else {
          updateQuota();
          if (accountSection(state.page)) void personalHome.refreshProfile({ force: true });
        }
        return true;
      } catch {
        if (current()) showToast(() => t('errors.networkSessionRetained'));
        return false;
      }
    }

    async function refreshBalance({ refreshHistory = true } = {}) {
      const token = state.authToken;
      const pending = validateStoredSession();
      const revision = sessionRevision;
      const ok = await pending;
      if (token !== state.authToken || revision !== sessionRevision) return;
      if (!ok) {
        state.creditsRemaining = state.creditsTotal = state.frozenPoints = null;
        updateQuota();
      }
      if (['generate', 'detail'].includes(state.page)) renderParameterOptions();
      if (refreshHistory) {
        historyPanel.invalidate();
        if (state.page === 'billing') void historyPanel.open();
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
    const searchInput = document.getElementById('inspirationSearch');
    const searchPanel = document.getElementById('searchHistoryPanel');
    const searchWrap = document.querySelector('.search-wrap');
    let composingSearch = false;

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

    function renderSearchTagSuggestions(tags) {
      const host = document.getElementById('searchTagSuggestions'), list = document.getElementById('searchTagList');
      host.classList.toggle('hidden', !tags.length);
      list.replaceChildren();
      for (const tag of tags) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'search-tag-chip';
        button.title = button.textContent = '#' + (tag.name || tag.slug);
        button.addEventListener('click', () => selectInspirationTag(tag));
        list.append(button);
      }
    }

    function closeSearchPanel() {
      searchPanel.classList.add('hidden');
      discovery.cancelSuggestions();
    }

    function updateInspirationSearch(query, tag = null) {
      filters.tag = tag;
      filters.query = tag ? '' : query;
      searchInput.value = tag ? '#' + (tag.name || tag.slug) : query;
      document.getElementById('searchClear').classList.toggle('hidden', !searchInput.value);
    }

    function commitInspirationSearch(value) {
      const query = value.trim().slice(0, searchInput.maxLength);
      updateInspirationSearch(query);
      if (query) {
        searchHistory = [query, ...searchHistory.filter(item => item !== query)].slice(0, 8);
        saveSearchHistory();
      }
      closeSearchPanel();
      if (workspace.compact) searchInput.blur();
      renderSearchHistory();
      void discovery.load(filters);
    }

    function syncInspirationCategory(category) {
      filters.category = category;
      document.querySelectorAll('.inspiration-category').forEach(button => {
        const active = button.dataset.category === category;
        button.classList.toggle('active', active);
        button.setAttribute('aria-pressed', String(active));
        if (active) button.scrollIntoView({ block: 'nearest', inline: 'nearest' });
      });
    }

    function selectInspirationTag(tag, fromDetail = false) {
      updateInspirationSearch('', tag);
      if (!fromDetail && !workspace.compact) searchInput.focus({ preventScroll: true });
      closeSearchPanel();
      if (fromDetail) {
        filters.category = 'recommended';
        route('inspiration', { skipAuth: true, newSearch: true });
        syncInspirationCategory(filters.category);
        document.querySelector('.inspiration-category.active').focus({ preventScroll: true });
      } else {
        if (workspace.compact) searchInput.blur();
        void discovery.load(filters);
      }
    }

    function route(page, options = {}) {
      clips.close();
      if (page === 'register') {
        if (!state.loggedIn) setAuthMode('register');
        page = 'login';
      }
      if (protectedRoutes.has(page) && !state.loggedIn) {
        if (state.authToken) return recoverSession(page);
        state.pendingIntent = { type: 'route', page };
        return route('login');
      }
      if (page === 'login' && state.loggedIn) {
        if (location.hash === '#login' || location.hash === '#register') history.replaceState(history.state, '', '#profile');
        return route('profile', options);
      }
      const transferringDraft = state.page === 'detail' && previousDraft && page === 'generate';
      if (state.page === 'detail' && page !== 'detail') {
        // Navigation must not silently turn a failed or pending reference into a text-only draft.
        if (page === 'generate' && previousDraft && (upload.busy || referenceImportRequest || upload.pending || state.draft.importFailed)) {
          showToast(() => t(upload.busy || referenceImportRequest ? 'generation.referenceUploadInProgress' : 'generation.refUploadFailed'));
          return;
        }
        if (transferringDraft && workspace.compact) {
          if (!canStartConversation(previousDraft)) return;
          if (state.currentSessionId && hasDraft(previousDraft)) phoneDrafts.set(state.currentSessionId, previousDraft);
          phoneDrafts.delete(null);
        }
        leaveSharedWork();
        closeQuickComposer(page === 'generate' || state.pendingIntent?.type === 'transfer');
      }
      const previous = state.page;
      if (previous === 'generate' && page !== 'generate') changeDraftContext({keepUpload: true});
      const section = accountSection(page);
      if (previous === 'redeem' && page !== 'redeem') rechargeRedeem.close();
      if (previous === 'recharge' && page !== 'recharge') paymentUi.stopPolling();
      if (previous === 'orders' && page !== 'orders') paymentUi.cancelBilling();
      if (previous === 'billing' && page !== 'billing') historyPanel.cancel();
      if (accountSection(previous) && !section) {
        rewards.close();
        personalHome.leave();
        closeProfile(false);
      }
      if (previous === 'author' && page !== 'author') publicAuthor?.leave();
      if (previous === 'login' && page !== 'login') {
        const leavingLink = !document.getElementById('wechatPending').classList.contains('hidden');
        wechat.leave();
        cancelAuthRequests();
        document.getElementById('loginSubmit').disabled = false;
        bindText(document.getElementById('loginError'), () => '');
        if (!state.loggedIn) { paymentReturn = null; state.pendingIntent = null; }
        resetInvitation();
        if (leavingLink || state.authMode === 'register' || page === 'detail') setAuthMode('login');
        document.getElementById('passwordInput').value = '';
        document.getElementById('verificationCodeInput').value = '';
      }
      if (page !== previous) state.previousPage = previous;
      if (previous === 'generate' && page !== previous) conversations.close(false);
      state.page = page;
      picker.close();
      const entry = page === 'login' || page === 'home';
      const visible = entry ? 'login' : section ? 'profile' : page;
      Object.entries(pages).forEach(([name, element]) => element.classList.toggle('hidden', name !== visible));
      showEntrance(entry ? (page === 'home' ? 'home' : state.authMode) : null, state.previousPage === 'home');
      if (!entry) checkAnnouncements();
      if (page === 'login' && previous !== page) void wechat.enter(options.wechatOutcome);
      document.getElementById('primaryNav').classList.toggle('hidden', entry);
      document.querySelectorAll('.nav-btn[data-route]').forEach(button => button.classList.toggle('active',
        button.dataset.route === page || (page === 'detail' && button.dataset.route === 'inspiration')));
      accountCenter.show(page, previous, options.source);
      if (section && state.loggedIn) {
        if (!accountSection(previous)) rewards.open(accountOptions);
        else if (page !== previous) rewards.refresh();
      }
      if (section && !accountSection(previous) && state.loggedIn && !options.freshSession) void refreshBalance({ refreshHistory: false });
      if (page === 'profile') personalHome.enter();
      if (page === 'recharge' && (previous !== page || paymentReturn)) {
        const context = options.resumed ? { resumed: options.resumed } : paymentReturn;
        paymentReturn = null;
        void paymentUi.page(context);
      }
      if (page === 'redeem') rechargeRedeem.open();
      if (page === 'billing') void historyPanel.open();
      if (page === 'orders') void paymentUi.billing();
      if (page === 'author') {
        currentAuthorId = options.authorId || currentAuthorId;
        if (currentAuthorId) void publicAuthor?.enter(currentAuthorId, { focusWorkId: options.focusWorkId });
      }
      if (page === 'inspiration') {
        const returning = previous === 'detail' && !standaloneDetail && !detailReturnAuthor && !options.newSearch && detailArtworks[state.selected];
        if (returning) void restoreInspiration(returning);
        else void discovery.load(filters, { refresh: true });
      }
      if (page === 'generate' && state.loggedIn) {
        // On a phone, returning from the account or gallery must not move a
        // draft (or an upload in progress) into a different conversation.
        if (!workspace.compact || transferringDraft || options.editDraft) {
          renderNewConversationState();
          applyDraft();
        } else if (previous !== 'generate') {
          workspace.close();
          applyGenerationFilters();
        }
        if (transferringDraft || options.editDraft) workspace.open(false);
        loadGenerationOptions();
        void ensureHistory();
      }
      const workId = page === 'detail' && (sharedId || detailArtworks[state.selected]?.id);
      const nextHash = page === 'author' ? 'author/' + currentAuthorId : page === 'orders' ? 'billing/orders'
        : page === 'detail' && workId ? 'detail/' + workId
        : page === 'login' && state.pendingIntent?.type === 'artwork' ? detailLoginHash(state.authMode, state.pendingIntent) || 'login'
        : page === 'login' && state.authMode === 'register' ? (invitationFromHash(location.hash) ? location.hash.slice(1) : 'register')
        : page;
      if (!options.keepRoot && location.hash !== '#' + nextHash) window.location.hash = nextHash;
      if (!section) window.scrollTo(0, 0);
    }

    let paymentReturn = null;
    const accountOptions = { state, session: () => state, refreshBalance, onUnauthorized: expireAccount, signal: lifecycle.signal };
    const accountCenter = mountAccountCenter(accountOptions);
    const paymentUi = createPaymentUi({ ...accountOptions, toast: showToast, route, escape: escapePublicText,
      onLinkEmail: trigger => openProfile(trigger,'email') });
    const rechargeRedeem = mountRechargeRedeem(accountOptions);
    const historyPanel = mountCreditHistory({
      ...accountOptions, request: fetch, mountPicker: mountAccountPicker,
      content: document.getElementById('creditHistoryContent'),
      dateHost: document.getElementById('creditHistoryDateFilter')
    });

    async function openAuthorPage(authorId, options = {}) {
      if (state.authToken && !state.userId) {
        const source = location.hash;
        await sessionIdentityReady;
        if (source !== location.hash || lifecycle.signal.aborted) return;
      }
      if (isOwnAuthor(authorId, state.userId)) { route('profile'); return; }
      route('author', { ...options, authorId });
    }

    function renderMasonry(start = 0) {
      const grid = document.getElementById('masonry');
      if (!start) grid.replaceChildren();
      const { items } = discovery.feed;
      const cards = items.slice(start).map((item, offset) => {
        const index = start + offset, safe = escapePublicText;
        const author = safe(item.authorIsDefault ? t('profile.creator') : item.author);
        const size = safe(item.pixelSize || '—');
        if (item.mediaType==='video') return `<div class="art-card" data-art-index="${index}"><img src="${safe(item.image)}" alt="${author} · ${size}"><span class="art-overlay"><span class="art-meta"><span class="art-author">${author}</span><span class="art-size">${size}</span></span></span></div>`;
        return `<button class="art-card" type="button" data-art-index="${index}" aria-label="${t("explore.openArtwork")}：${author} · ${size}"><img src="${safe(item.image)}" alt="${author} · ${size}"><span class="art-overlay"><span class="art-meta"><span class="art-author">${author}</span><span class="art-size">${size}</span></span><span class="same-chip">${h("explore.recreate")}</span></span></button>`;
      }).join('');
      grid.insertAdjacentHTML('beforeend', cards);
      for (let index = start; index < items.length; index++) {
        const card = grid.children[index], image = card.querySelector('img'), artwork = items[index];
        if (artwork.pixelWidth > 0 && artwork.pixelHeight > 0) {
          image.width = artwork.pixelWidth;
          image.height = artwork.pixelHeight;
        }
        card.addEventListener('click', () => openDetail(index, discovery.feed.items, null));
        if(artwork.mediaType==='video') {
          const trigger=clipTrigger(card,artwork,clips);
          bindAttr(trigger,'aria-label',()=>t('video.play')+' · '+artwork.author+' · '+t('video.seconds',{p0:artwork.durationSeconds}));
          continue;
        }
        const updateSize = () => {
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
      }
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

    function openDetail(index, collection = detailArtworks, returnAuthor = detailReturnAuthor, standalone = false) {
      const item = collection[index];
      if (!item) return;
      leaveSharedWork();
      standaloneDetail = standalone;
      sharedId = item.id;
      document.getElementById('sharedState').classList.add('hidden');
      detailLayout.classList.remove('hidden');
      detailLayout.querySelector('.pager').classList.toggle('hidden', collection.length <= 1);
      shareButton.classList.toggle('hidden', !detailId('detail/' + item.id));
      detailArtworks = collection; detailReturnAuthor = returnAuthor; state.selected = index;
      closeQuickComposer(false);
      document.querySelector('.detail-panel').scrollTop = 0;
      const image = document.getElementById('detailImage');
      const clip=item.mediaType==='video';
      image.classList.toggle('hidden',clip);
      document.getElementById('useReference').classList.toggle('hidden',clip);
      const renderFile = (width, height) => bindText(document.getElementById('detailFile'), () =>
        t('generation.fileInfo') + '   ' + fileDescription(width, height, item.contentType));
      renderFile(item.pixelWidth, item.pixelHeight);
      image.onload = () => renderFile(image.naturalWidth, image.naturalHeight);
      image.onerror = () => {
        if (state.page !== 'detail' || detailArtworks[state.selected] !== item) return;
        if (standaloneDetail) showDetailState('errors.imageDisplay', true);
        else bindText(document.getElementById('detailFile'), () => t('errors.imageDisplay'));
      };
      if (clip) {
        image.onerror=image.onload=null;
        image.removeAttribute('src');
        const player=document.createElement('video');
        player.id='detailVideo';
        player.className='detail-image';
        player.controls=player.playsInline=true;
        player.preload='metadata';
        player.poster=item.image;
        player.setAttribute('aria-label',item.title || t('video.play'));
        player.onerror=()=>bindText(document.getElementById('detailFile'),()=>t('video.error'));
        if(item.videoUrl)player.src=item.videoUrl;
        image.after(player);
      } else image.src = item.image;
      const title = artworkTitle(item);
      image.alt = title;
      bindText(document.getElementById('detailAuthor'),()=>item.authorIsDefault?t('profile.creator'):item.author);
      const avatar = document.getElementById('detailAvatar'); bindText(avatar, () => item.authorIsDefault?t('profile.creatorInitial'):[...item.author][0] || t("profile.creatorInitial"));
      if (item.authorAvatar) { const image = document.createElement('img'); image.src = item.authorAvatar; image.alt = ''; image.addEventListener('error', () => image.remove(), { once: true }); avatar.append(image); }
      const authorLink = document.getElementById('detailAuthorLink');
      authorLink.href = item.authorId ? `#author/${item.authorId}` : '#inspiration';
      bindAttr(authorLink, 'aria-label', () => t("profile.viewNamedAuthor", {p0: item.authorIsDefault?t('profile.creator'):item.author}));
      document.getElementById('detailTitle').textContent = title;
      bindText(document.getElementById('detailDate'), () => item.publishedAt ? (t("explore.publishedDate", {p0: new Date(item.publishedAt).toLocaleDateString(getLocale())})) : (t("explore.publicInspiration")));
      renderArtworkTags(document.getElementById('detailTagsSection'), item, tag => selectInspirationTag(tag, true));
      document.getElementById('detailPrompt').textContent = item.prompt;
      document.getElementById('detailPrompt').classList.add('prompt-text-collapsed');
      document.getElementById('detailPromptToggle').classList.add('hidden');
      document.getElementById('detailPromptToggle').setAttribute('aria-expanded', 'false');
      bindText(document.getElementById('detailPromptToggle'), () => t("generation.expandPrompt"));
      const chips = document.getElementById('detailSpecs');
      chips.replaceChildren();
      const type = document.createElement('strong');
      bindText(type, () => item.modelName || t('generation.historicModel'));
      chips.append(type);
      const specs=()=>clip ? {
        mode:t('video.mode.'+item.videoMode),ratio:item.ratio,resolution:item.resolution,
        duration:t('video.seconds',{p0:item.durationSeconds}),outputFormat:'MP4'
      } : workSettings(item);
      for (const key of Object.keys(specs())) {
        const chip = document.createElement('span');
        const label = document.createElement('span'), value = document.createElement('strong');
        bindText(label, () => t(({mode:'video.modeLabel',duration:'video.duration'})[key] || 'generation.short.' + key));
        bindText(value, () => specs()[key]);
        chip.append(label, value);
        chips.append(chip);
      }
      renderFollowButton(document.getElementById('detailFollow'), false);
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

    function transferToGenerate(withReference, checked = false) {
      const item = detailArtworks[state.selected];
      if (!item || submitting || checkingAction || (withReference && item.mediaType==='video')) return;
      // A session may have expired while the visitor was reading the public work.
      if (state.authToken && !checked) {
        void resumeDetailAction(item, withReference);
        return;
      }
      // Text can be edited in memory before sign-in. Importing an image needs an authenticated owner.
      if (!state.loggedIn && withReference) {
        state.pendingIntent = { type: 'artwork', id: item.id, action: 'reference' };
        setAuthMode('register');
        route('login');
        document.getElementById('usernameInput').focus({ preventScroll: true });
        return;
      }
      if (upload.busy || referenceImportRequest || upload.pending) {
        showToast(() => t(upload.busy || referenceImportRequest ? 'generation.referenceUploadInProgress' : 'generation.refUploadFailed'));
        return;
      }
      changeDraftContext();
      previousDraft ??= state.draft;
      const { draft, missing } = item.mediaType==='video'
        ? {draft:videoDraft({prompt:item.prompt,modelId:item.modelId,modelName:item.modelName,
            aspectRatio:item.ratio,resolution:item.resolution,videoParameters:{mode:item.videoMode,durationSeconds:item.durationSeconds}}),missing:[]}
        : draftFromWork(item, supported);
      if (withReference && !video() && referenceKeys(state.draft).length) {
        // Append only the chosen public result to this user's own draft.
        state.draft = {...state.draft};
      } else state.draft = draft;
      const composer = document.getElementById('generateComposer');
      document.getElementById('detailPage').append(composer);
      composer.classList.add('detail-composer');
      document.querySelector('.detail-layout').classList.add('has-detail-composer');
      applyDraft();
      document.getElementById('generatePrompt').focus({ preventScroll: true });
      if (withReference) void importPublicReference(item.image);
      if (missing.length) showToast(() => t('generation.useDefaults'));
      else if (!withReference) showToast(() => t('generation.promptApplied'));
    }

    async function resumeDetailAction(item, withReference) {
      const check = checkingAction = {};
      for (const button of creationActions) button.setAttribute('aria-busy', 'true');
      const current = () => checkingAction === check && state.page === 'detail'
        && detailArtworks[state.selected] === item && !lifecycle.signal.aborted;
      try {
        await sessionIdentityReady;
        if (!current()) return;
        if (state.authToken && !await validateStoredSession() && state.authToken) return;
        if (!current()) return;
        clearActionCheck();
        transferToGenerate(withReference, true);
      } finally {
        if (checkingAction === check) clearActionCheck();
      }
    }

    function submitDetailGeneration() {
      if (upload.busy || referenceImportRequest || upload.pending || state.draft.importFailed) return;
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
      if(item.mediaType==='video')return clips.open(item.id,null,true,item.videoUrl);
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
      link.download = `mengmoai-${Date.now()}.${extension}`;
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
    const expiredReferences = new Set();
    const temporaryReferences = new Set();
    const video=()=>isVideo(state.draft);
    const pairedDrafts = new WeakMap();
    const requiredReference = () => video()?Boolean(currentMode?.reference):!selectedOptions?.modes.some(mode => mode.id === 'text');
    function disposePreview(reference) {
      if (referencePreviewUrls.has(reference)) URL.revokeObjectURL(referencePreviewUrls.get(reference));
      referencePreviewUrls.delete(reference);
    }

    async function previewReference(key) {
      if (referencePreviewUrls.has(key)) return referencePreviewUrls.get(key);
      if (!key?.startsWith('reference/') || !state.authToken || expiredReferences.has(key)) throw Error();
      if (referencePreviewRequests.has(key)) return referencePreviewRequests.get(key);
      const token=state.authToken;
      const pending = (async()=>{
        const response=await fetch('/api/user/generation/reference-images/'+encodeURIComponent(key.slice(10)),{
          headers:{Authorization:'Bearer '+token}, signal:lifecycle.signal, cache:'no-store'
        });
        if (token!==state.authToken || lifecycle.signal.aborted) return;
        if (!response.ok) {
          if (response.status===404 || response.status===410) {
            expiredReferences.add(key);
            if (referenceKeys(state.draft).includes(key)) { clearQuote(); refreshReferences(); }
          }
          throw Error();
        }
        const blob=await response.blob();
        if (token!==state.authToken || lifecycle.signal.aborted || !upload.rows.some(r=>r.key===key)) return;
        const url=URL.createObjectURL(blob);
        referencePreviewUrls.set(key,url);
        const row=upload.rows.find(r=>r.key===key);
        if (row && !row.bytes) row.bytes=blob.size;
        return url;
      })();
      referencePreviewRequests.set(key,pending);
      try { return await pending; }
      finally { if (referencePreviewRequests.get(key)===pending) referencePreviewRequests.delete(key); }
    }

    function releaseReference(key) {
      if (!key || [state.draft,previousDraft,...phoneDrafts.values()].some(draft=>referenceKeys(draft).includes(key)||referenceKeys(pairedDrafts.get(draft)).includes(key))) return;
      disposePreview(key);
      // Only discard an unsubmitted temporary upload from this editor.
      if (!temporaryReferences.has(key) || submitting || !state.authToken ||
          [...unconfirmedSubmissions.values()].some(({body})=>body.referenceObjectKey===key || body.referenceObjectKeys?.includes(key))) return;
      temporaryReferences.delete(key);
      referenceMetadata.delete(key);
      void fetch('/api/user/generation/reference-images/'+encodeURIComponent(key.slice(10)),{
        method:'DELETE', headers:{ Authorization:'Bearer '+state.authToken }
      }).catch(()=>{});
    }

    function removeReferenceImage() {
      const row=upload.original[0];
      if (!row || submitting || switchingModel) return;
      if(video() && !currentMode?.reference && !confirm(t('video.remove')))return;
      upload.remove(row.id);
      syncSelection();
      refreshReferences();
      document.getElementById('generatePrompt').focus();
      if (!video()) showToast(()=>t(requiredReference()?'generation.referenceRequired':'generation.referencesToText'));
    }

    function refreshReferences() {
      upload.sync();
      if (upload.editing) { organizer.refresh(); return; }
      const rows=upload.original;
      const ready=document.getElementById('referenceReady');
      const complete=rows.filter(r=>r.phase==='ready' && !expiredReferences.has(r.key)).length;
      ready.classList.toggle('hidden',!rows.length || complete!==rows.length);
      ready.textContent=rows.length<=1?t('generation.refUploadSuccess'):t('generation.referencesReady',{p0:complete});
      renderReferenceStrip(document.getElementById('generateRefStrip'),rows,{
        max:referenceLimits()?.max??rows.length, preview:previewReference, organize:organizeReferences, remove:removeReferenceImage
      });
      updateUploadStatus();
      syncSelection();
      renderParameterOptions();
    }

    function applyDraft() {
      for (const key of referencePreviewUrls.keys()) if (!referenceKeys(state.draft).includes(key)) disposePreview(key);
      const prompt = document.getElementById('generatePrompt');
      if (prompt.value !== state.draft.prompt) prompt.value = state.draft.prompt;
      const privacyHint = document.getElementById('draftPrivacyHint');
      privacyHint.classList.toggle('hidden', !state.draft.privateContent);
      bindText(privacyHint, () => t('generation.inheritedPrivacy'));
      if(directory && directory.media!==video()) {
        directory=null;modelOptions.clear();pricingFailed=false;clearQuote();
      }
      if(video())closeTagMenu();
      syncSelection();
      refreshReferences();
      if (state.loggedIn && ['generate', 'detail'].includes(state.page)) void loadGenerationOptions();
      if (typeof renderGenerationTags === 'function') renderGenerationTags();
      updateQuota();
    }

    const supported = { ratio: IMAGE_RATIOS, resolution: IMAGE_RESOLUTIONS, count: IMAGE_COUNTS,
      quality: IMAGE_QUALITIES, outputFormat: IMAGE_FORMATS };
    let choices = supported;
    let directory = null;
    let videoCatalog=null, videoCatalogError=false, catalogEpoch=0;
    const modelOptions = new Map();
    const boundModel = new WeakMap();
    const rememberedSettings = new WeakMap();
    const activeSettings = new WeakMap();
    function parkSettings(draft, key) {
      const parking = rememberedSettings.get(draft) || new Map();
      if (key) parking.set(key, Object.fromEntries([...selectionKeys, 'outputCompression', 'background'].map(name => [name, draft[name]])));
      rememberedSettings.set(draft, parking);
      return parking;
    }
    const referenceMetadata = new Map();
    const unconfirmedSubmissions = new Map();
    let selectedOptions = null;
    let currentMode = null;
    let generationOptionsRequest = null;
    let modelSelectionRevision = 0;
    let promptComposing = false;
    let generationOptionsLoaded = false;
    let pricingFailed = false;
    let generationAvailable = false;
    let referenceImageAvailable = false;
    let modelUnavailable = false;
    let switchingModel = null;
    let quoteRefreshAttempt = null;
    let pricingNotice = null;
    let selectionNotice = null;
    let quoteState = null;
    let quoteTimer = null;
    let quoteExpiry = null;
    let referenceImportRequest = null;
    let draftContextVersion = 0;
    let submitting = false;
    const tagMenu = document.getElementById('generationTagMenu');
    const tagChips = document.getElementById('generationTagChips');
    let tagQuerySequence = 0;
    let tagQueryTimer = null;
    function renderGenerationTags() {
      tagChips.replaceChildren();
      const tags = Array.isArray(state.draft.tags) ? state.draft.tags : [];
      for (const tag of tags) {
        const chip = document.createElement('span'); chip.className = 'generation-tag-chip'; chip.setAttribute('role', 'listitem');
        const label = document.createElement('span'); label.textContent = `#${tag.name || '标签'}`;
        const remove = document.createElement('button'); remove.type = 'button'; remove.className = 'generation-tag-remove';
        remove.dataset.removeTag = tag.id; remove.setAttribute('aria-label', `移除标签 ${tag.name || '标签'}`);
        remove.textContent = '×'; remove.disabled = submitting; chip.append(label, remove); tagChips.append(chip);
      }
      tagChips.classList.toggle('hidden', !tags.length);
    }
    function closeTagMenu() {
      tagQuerySequence++;
      if (tagQueryTimer) clearTimeout(tagQueryTimer);
      tagQueryTimer = null; tagMenu.classList.add('hidden'); tagMenu.replaceChildren();
    }
    function renderTagMenu(items, failed = false) {
      tagMenu.replaceChildren();
      if (failed) {
        const message = document.createElement('span'); message.className = 'generation-tag-menu-message';
        message.setAttribute('role', 'status'); message.textContent = '标签读取失败。';
        const retry = document.createElement('button'); retry.type = 'button'; retry.className = 'generation-tag-option'; retry.textContent = '重试';
        retry.addEventListener('click', () => { const field=document.getElementById('generatePrompt'); void searchGenerationTags(field,field.selectionStart); }, {once:true});
        tagMenu.append(message,retry);
      } else if (!items.length) {
        const empty=document.createElement('span');empty.className='generation-tag-menu-message';empty.setAttribute('role','status');empty.textContent='没有匹配的系统标签';tagMenu.append(empty);
      } else {
        const selected=new Set(generationTagIds(state.draft.tags));
        for(const item of items){
          const option=document.createElement('button');option.type='button';option.className='generation-tag-option';option.setAttribute('role','option');
          option.setAttribute('aria-selected',selected.has(item.id)?'true':'false');option.textContent=`#${item.name}`;option.disabled=selected.has(item.id)||selected.size>=5;
          option.addEventListener('click',()=>selectGenerationTag(item));
          option.addEventListener('keydown',event=>{
            if(event.key==='Escape'){event.preventDefault();closeTagMenu();document.getElementById('generatePrompt').focus();}
            else if(event.key==='ArrowDown'||event.key==='ArrowUp'){event.preventDefault();const options=[...tagMenu.querySelectorAll('.generation-tag-option:not(:disabled)')];const at=options.indexOf(option);options[(at+(event.key==='ArrowDown'?1:options.length-1))%options.length]?.focus();}
          });tagMenu.append(option);
        }
      }
      tagMenu.classList.remove('hidden');
    }
    async function searchGenerationTags(promptField, caret) {
      const query=tagQueryAt(promptField.value,caret);
      if(query===null||!state.authToken){closeTagMenu();return;}
      const sequence=++tagQuerySequence;
      try{
        const response=await fetch(`/api/user/generation/tags?q=${encodeURIComponent(query)}&limit=20`,{headers:{Authorization:`Bearer ${state.authToken}`}});
        if(!response.ok)throw new Error('tag-query-failed');
        const result=await response.json();
        if(sequence!==tagQuerySequence||query!==tagQueryAt(promptField.value,promptField.selectionStart))return;
        renderTagMenu(Array.isArray(result)?result.filter(row=>row&&typeof row.id==='string'&&typeof row.name==='string'):[]);
      }catch{if(sequence===tagQuerySequence)renderTagMenu([],true);}
    }
    function scheduleTagSearch() {
      if(video())return closeTagMenu();
      const prompt=document.getElementById('generatePrompt');
      if(tagQueryAt(prompt.value,prompt.selectionStart)===null){closeTagMenu();return;}
      if(tagQueryTimer)clearTimeout(tagQueryTimer);
      tagQueryTimer=setTimeout(()=>{tagQueryTimer=null;void searchGenerationTags(prompt,prompt.selectionStart);},120);
    }
    function selectGenerationTag(tag) {
      const added=addGenerationTag(state.draft.tags,tag);
      if(!added.added){if(added.reason==='limit')showToast(()=> '每个生成任务最多选择 5 个标签。');return;}
      state.draft.tags=added.tags;renderGenerationTags();closeTagMenu();updateSubmitState();
      document.getElementById('generatePrompt').focus({preventScroll:true});
    }
    const workspace = mountMobileWorkspace(lifecycle.signal);
    observeComposerSpace(document.getElementById('timeline'), document.getElementById('generateComposer'), lifecycle.signal);
    const modelPicker = mountModelPicker({
      list: (query, offset) => fetchCatalog(state.authToken, query, offset),
      lookup: id => readOptions(state.authToken, id),
      choose: chooseModel, signal: lifecycle.signal,
    });
    const picker = mountGenerationPicker(document.getElementById('parameterBar'), (key, value) => {
      if (key==='type')return switchMedia(value);
      if (!choices[key]?.includes(value) || submitting || switchingModel) return;
      if (key==='mode')return switchVideoMode(value);
      state.draft[key] = value;
      if (key === 'outputFormat') {
        const { background, outputCompression } = reconcileSelection(state.draft, currentMode).settings;
        Object.assign(state.draft, {background, outputCompression});
      }
      selectionNotice = null;
      scheduleQuote();
      renderParameterOptions();
    }, button => modelPicker.open(displayedModel(), button, video()), lifecycle.signal);
    const referenceLimits = () => video()?currentMode?.reference:selectedOptions?.modes.find(mode => mode.reference)?.reference;
    function referenceDescription(limits) {
      return t('generation.modelReferenceLimit', {
        p0: limits.formats.map(format => format.split('/').at(-1).toUpperCase()).join('/'),
        p1: limits.maxBytes / 1_000_000,
      })+' · '+t('generation.referencesLimit',{p0:limits.max,p1:(limits.maxTotalBytes??limits.maxBytes)/1_000_000});
    }

    const upload = referenceBatch({
      session: () => state.authToken, draft: () => state.draft, required:requiredReference,
      canUpload: () => generationOptionsLoaded && generationAvailable && referenceImageAvailable && !submitting && !switchingModel,
      limits: referenceLimits, describeLimits: referenceDescription,
      selection: () => selectedOptions && { modelId: selectedOptions.model.id, modelVersion: selectedOptions.model.version, mode: video()?currentMode.id:'reference' },
      unavailableHint: referenceHint, metadata:key=>referenceMetadata.get(key), release:releaseReference,
      refresh: refreshReferences, notify: showToast,
      progress: row=>{ organizer.progress(row); if (!upload.editing) updateUploadStatus(); },
      remember: (reference, url, metadata) => {
        referencePreviewUrls.set(reference, url);
        referenceMetadata.set(reference, metadata);
        temporaryReferences.add(reference);
        delete state.draft.importFailed;
      }
    });
    const organizer=referencePanel({
      batch:upload, preview:previewReference, limits:referenceLimits, required:requiredReference,
      unavailable:row=>expiredReferences.has(row.key), incompatible:row=>incompatibleReference(row.key), signal:lifecycle.signal,
      choose:id=>{
        const field=document.createElement('input');
        field.type='file';
        field.accept=document.getElementById('referenceFileInput').accept;
        const draft=state.draft;
        field.onchange=()=>{
          if (draft===state.draft && upload.editing && field.files?.length) upload.upload(field.files[0],id);
        };
        field.click();
      },
      changed:(original,keys,moved)=>{
        if (!keys.length) showToast(()=>t(requiredReference()?'generation.referenceRequired':'generation.referencesToText'));
        else if (moved) showToast(()=>t('generation.referencesChanged'));
      },
    });
    function organizeReferences() {
      if (!submitting && !switchingModel && !organizer.active) void organizer.open();
    }
    const failedRow=()=>upload.original.find(row=>row.phase==='failed' || row.phase==='expired' || expiredReferences.has(row.key));
    const statusUpload=uploadStatus({
      cancel:()=>{ if(upload.original.length>1) organizeReferences(); else removeReferenceImage(); },
      retry:()=>{ const row=failedRow(); if (row) upload.retry(row.id); },
      choose:organizeReferences
    });
    function updateUploadStatus() {
      const rows=upload.original;
      const error=failedRow();
      const pending=rows.find(row=>row.phase!=='ready');
      const multiple=rows.length>1;
      document.getElementById('referenceUploadCancel').textContent=multiple?t('generation.referencesOpen'):t('common.cancel');
      if (error) {
        const ratioProblem=video() && currentMode?.reference && error.action==='choose';
        statusUpload({phase:'failed',action:error.action==='retry'?'retry':multiple?null:'choose',
          message:ratioProblem?()=>t('video.notFit')+' '+videoRequirement(currentMode):()=>t('generation.referencesFailed',{p0:rows.indexOf(error)+1,p1:error.message?.()||t('generation.referencesExpired')})});
      } else if (!pending) statusUpload({phase:'idle'});
      else if(!multiple && pending.message) statusUpload(pending);
      else statusUpload({phase:'uploading',message:()=>t('generation.referencesProgress',{
        p0:rows.filter(row=>row.phase==='ready').length,p1:rows.length
      })});
    }
    function incompatibleReference(key) {
      const meta = referenceMetadata.get(key);
      if (!selectedOptions || !key) return false;
      if (!currentMode?.reference) return true;
      return video() ? Boolean(meta && !videoRatio(meta, currentMode.reference)) : !fitsReference(currentMode, meta);
    }
    function invalidReferences() {
      const keys = referenceKeys(state.draft), limit = referenceLimits();
      return keys.some(key => !key || expiredReferences.has(key) || incompatibleReference(key))
        || Boolean(limit && (keys.length > limit.max || totalBytes(upload.original) > limit.maxTotalBytes));
    }

    function changeDraftContext({keepUpload = false} = {}) {
      draftContextVersion++;
      organizer.close();
      promptComposing = false;
      switchingModel?.abort();
      switchingModel = null;
      picker.close();
      modelPicker.close();
      clearQuote();
      quoteRefreshAttempt = null;
      pricingNotice = selectionNotice = null;
      if (!keepUpload) {
        referenceImportRequest = null;
        if (upload.pending) {
          upload.reset();
          refreshReferences();
          clearQuote();
        }
      }
    }

    async function generationRequest(token, path, input) {
      const response = await fetch('/api/user/generation' + path, {
        cache: 'no-store', signal: lifecycle.signal,
        headers: { Authorization: 'Bearer ' + token, ...(input === undefined ? {} : {'Content-Type': 'application/json'}) },
        ...(input === undefined ? {} : { method: 'POST', body: JSON.stringify(input) }),
      });
      const result = await response.json().catch(() => null);
      if (!response.ok || !result) {
        const error = apiError(result, path === '/quote' ? 'generation.pricingUnavailable' : 'errors.parametersLoad', {status: response.status});
        error.code = result?.code;
        throw error;
      }
      return result;
    }

    function fetchCatalog(token, query = '', offset = 0, clip=video()) {
      return generationRequest(token, '/models?' + new URLSearchParams({mediaType:clip?'video':'image', q:query, offset}));
    }

    async function readOptions(token, id) {
      const clip=video();
      const result=await generationRequest(token,'/options?'+new URLSearchParams({modelId:id,...(clip?{mediaType:'video'}:{})}));
      return clip?videoOptions(result):result;
    }

    function switchMedia(kind) {
      if ((kind==='video')===video() || state.page!=='generate' || submitting || switchingModel)return;
      if(kind==='video' && videoCatalogError) {
        videoCatalogError=false;renderParameterOptions();
        void loadGenerationOptions();
        return;
      }
      if (upload.pending || referenceImportRequest || promptComposing || organizer.active)
        return showToast(()=>t('generation.waitForUploadBeforeSwitch'));
      const before=state.draft, after=pairedDrafts.get(before) || (kind==='video'?videoDraft():newGenerationDraft());
      pairedDrafts.set(before,after);pairedDrafts.set(after,before);
      changeDraftContext();
      state.draft=after;
      applyDraft();
    }

    function switchVideoMode(mode) {
      const draft=state.draft;
      if(!video() || mode===draft.mode)return;
      if(upload.pending || organizer.active)return showToast(()=>t('generation.waitForUploadBeforeSwitch'));
      if(mode==='text' && draft.reference){
        if(!confirm(t('video.remove')))return;
        const old=draft.reference;
        setReferences(draft,[]);releaseReference(old);
      }
      draft.mode=mode;
      selectionNotice=pricingNotice=null;
      refreshReferences();
    }


    function requestedModel(draft = state.draft) {
      return draft.modelId || boundModel.get(draft) || null;
    }

    function displayedModel() {
      const id = requestedModel();
      if (modelUnavailable || !id) return null;
      const model = selectedOptions?.model || directory?.items.find(candidate => candidate.id === id);
      return model ? {...model, defaultModel: directory?.defaultId === id} : null;
    }

    function syncSelection({fresh = false, update = true} = {}) {
      const draft = state.draft;
      const id = requestedModel() || (!draft.requiresModelSelection && directory?.defaultId);
      const options = modelOptions.get(id);
      selectedOptions = options || null;
      updatePromptLengthHint();
      generationOptionsLoaded = Boolean(options || directory);
      generationAvailable = Boolean(options);
      modelUnavailable = Boolean(requestedModel() && directory && !options);
      if(video()) {
        const old=draft.mode && [draft.mode,draft.resolution,draft.duration,draft.ratio].join('/');
        const next=selectVideo(draft,options,referenceMetadata.get(draft.reference));
        choices=next.choices;currentMode=next.mode;
        referenceImageAvailable=Boolean(next.mode?.reference);
        if(options && !requestedModel())boundModel.set(draft,id);
        if(options && old && old!==[draft.mode,draft.resolution,draft.duration,draft.ratio].join('/') && !draft.reference)
          selectionNotice={key:'video.changed'};
        scheduleQuote();
        return;
      }
      const mode = modeFor(options, draft);
      referenceImageAvailable = Boolean(options?.modes.some(mode => mode.reference));
      choices = options ? offeredChoices(mode) : supported;
      const oldKey = activeSettings.get(draft);
      const key = mode && id + ':' + mode.id;
      const changedMode = oldKey !== key;
      const remembered = changedMode && oldKey && key && update && !fresh
        ? parkSettings(draft,oldKey).get(key) : null;
      if (key) activeSettings.set(draft,key);
      currentMode = mode;
      if (mode && update) {
        const isNew = !requestedModel() && !draft.sourceTaskId && draft.ratio === '智能' && draft.resolution === '2K'
          && draft.count === 1 && draft.quality === 'medium' && draft.outputFormat === 'jpeg';
        const {settings,changes} = reconcileSelection(draft, mode, remembered, fresh || isNew);
        // Preserve unresolved upgrades between rerenders until a value is manually selected.
        for (const key of ['count','resolution']) {
          if (requestedModel() && draft[key] == null && !fresh) settings[key] = null;
        }
        Object.assign(draft, settings);
        if (!requestedModel()) boundModel.set(draft, id);
        if (!fresh && !isNew && changedMode && changes.length) selectionNotice = {key: 'generation.reviewUpdatedSettings'};
      }
      scheduleQuote();
    }

    async function loadGenerationOptions({reprice = false} = {}) {
      const token = state.authToken;
      if (!token || !['generate', 'detail'].includes(state.page)) return false;
      const draft = state.draft;
      const context = draftContextVersion, selection = modelSelectionRevision;
      if (generationOptionsRequest?.draft === draft && generationOptionsRequest.context === context
          && generationOptionsRequest.selection === selection) {
        generationOptionsRequest.reprice ||= reprice;
        return generationOptionsRequest.promise;
      }
      const isCurrent = () => token === state.authToken && state.draft === draft && context === draftContextVersion && selection === modelSelectionRevision && !lifecycle.signal.aborted;
      if (pricingFailed) { pricingFailed = false; renderParameterOptions(); }
      const catalogTicket=++catalogEpoch;
      if(!video() && state.page==='generate'){
        const accept=()=>isCurrent() && catalogTicket===catalogEpoch;
        void fetchCatalog(token,'',0,true).then(response=>{
          if(!accept())return;
          videoCatalog=response;videoCatalogError=false;renderParameterOptions();
        }).catch(()=>{if(accept()){videoCatalog=null;videoCatalogError=true;renderParameterOptions();}});
      }
      const request = {draft, context, selection, reprice};
      request.promise = (async () => {
        try {
          const next = await fetchCatalog(token);
          if (!isCurrent()) return false;
          const id = requestedModel(draft) || (!draft.requiresModelSelection && next.defaultId);
          let options = null;
          if (id) {
            try { options = await readOptions(token, id); }
            catch (error) { if (error.code !== 'MODEL_UNAVAILABLE') throw error; }
          }
          if (!isCurrent()) return false;
          if (directory?.revision !== next.revision) modelOptions.clear();
          directory = {...next,media:video()};
          if(video()){videoCatalog=next;videoCatalogError=false;}
          if (options) modelOptions.set(id, options);
          else if (id) modelOptions.delete(id);
          syncSelection();
          if (request.reprice || quoteState?.result) scheduleQuote({force: true, delay: 0});
          renderParameterOptions();
          return Boolean(options);
        } catch (error) {
          if (!isCurrent()) return false;
          pricingFailed = true;
          clearQuote();
          renderParameterOptions();
          return false;
        } finally {
          if (generationOptionsRequest === request) generationOptionsRequest = null;
        }
      })();
      generationOptionsRequest = request;
      return request.promise;
    }

    function clearQuote() {
      clearTimeout(quoteTimer); clearTimeout(quoteExpiry);
      quoteTimer = quoteExpiry = null;
      quoteState = null;
    }

    function scheduleQuote({force = false, delay = 360} = {}) {
      if (!state.loggedIn || !['generate', 'detail'].includes(state.page) || !selectedOptions || pricingFailed || upload?.pending || invalidReferences() || referenceImportRequest || state.draft.importFailed || promptComposing
          || (currentUnconfirmed() && state.page === 'generate')) { clearQuote(); return; }
      const draft = state.draft;
      const input = quoteInput(draft, selectedOptions, currentMode, t('generation.referencePrompt'));
      if (!input) { clearQuote(); pricingNotice = null; return; }
      const signature = JSON.stringify(input);
      // A publication refresh may reprice the same selection. A user edit is a new estimate.
      const selection = JSON.stringify({...input, modelVersion: undefined});
      const token = state.authToken, session = state.currentSessionId, context = draftContextVersion;
      if (!force && quoteState?.signature === signature && quoteState.draft === draft && quoteState.session === session) return;
      if (pricingNotice?.selection && pricingNotice.selection !== selection) pricingNotice = null;
      if (pricingNotice) pricingNotice.selection = selection;
      const lastPrice = quoteState?.draft === draft && quoteState.session === session && quoteState.selection === selection
        ? quoteState.result?.price ?? quoteState.lastPrice : null;
      clearQuote();
      const pending = quoteState = {signature, selection, lastPrice, draft, session, input, pending: true};
      const current = () => quoteState === pending && state.authToken === token && state.draft === draft
        && draftContextVersion === context && state.currentSessionId === session && !lifecycle.signal.aborted;
      quoteTimer = setTimeout(async () => {
        if (!current()) return;
        try {
          const result = await generationRequest(token, '/quote', input);
          if (!current() || result.modelVersion !== input.modelVersion) return;
          if(result.videoParameters)result.price=result.videoParameters;
          quoteRefreshAttempt = null;
          if (lastPrice && lastPrice.total !== result.price.total) {
            pricingNotice = { key: 'errors.pricingChanged', previousTotal: lastPrice.total, selection };
          }
          pending.result = result;
          const wait = Date.parse(result.expiresAt) - Date.now();
          if (result.quoteId && wait > 0) quoteExpiry = setTimeout(() => {
            if (!current()) return;
            pricingNotice = { key: 'errors.quoteExpired', previousTotal: result.price.total, selection };
            scheduleQuote({force: true, delay: 0});
            renderParameterOptions();
          }, wait + 50);
        } catch (error) {
          if (!current()) return;
          pending.error = error;
          if (['MODEL_UNAVAILABLE', 'MODEL_CHANGED', 'PRICING_CHANGED'].includes(error.code)
              && quoteRefreshAttempt !== signature) {
            quoteRefreshAttempt = signature;
            void loadGenerationOptions({reprice: true});
          }
        } finally {
          if (current()) { pending.pending = false; renderParameterOptions(); }
        }
      }, delay);
    }

    function videoRequirement(mode) {
      const ref=mode.reference;
      return t('video.required',{p0:t(mode.id==='first'?'video.first':'video.image'),p1:ref.ratios.join(' / '),p2:ref.maxBytes/1000000});
    }

    function estimatedCostLabel() {
      if(video() && !pricingFailed) {
        if(modelUnavailable)return t('video.unavailable');
        if(generationOptionsLoaded && !generationAvailable)return t('video.off');
        if(quoteState?.error?.code==='MODEL_UNAVAILABLE')return t('video.unavailable');
      }
      if (pricingFailed) return t('generation.pricingUnavailable');
      if (modelUnavailable) return t('errors.imageModelUnavailable');
      if (state.draft.requiresModelSelection && directory?.total) return t('generation.chooseImageModel');
      if (generationOptionsLoaded && !generationAvailable) return t('generation.noModelRoute');
      if (quoteState?.error) return errorText(quoteState.error, 'generation.pricingUnavailable');
      if (quoteState?.result) return t('credits.estimate', {p0: quoteState.result.price.total});
      if (promptUsage(state.draft, selectedOptions).over) return t('generation.shortenPrompt');
      if (generationAvailable && !quoteState) return t('generation.chooseNewParameters');
      return t('generation.pricingLoading');
    }

    async function chooseModel(model) {
      if (submitting || switchingModel || upload.pending || referenceImportRequest) {
        showToast(() => t('generation.waitForUploadBeforeSwitch')); return;
      }
      const draft = state.draft, token = state.authToken, context = draftContextVersion;
      const controller = new AbortController();
      const current = () => switchingModel === controller && draft === state.draft && token === state.authToken && context === draftContextVersion && !lifecycle.signal.aborted;
      switchingModel = controller;
      renderParameterOptions();
      try {
        const options = await readOptions(token, model.id);
        if (!current()) return;
        // Read old private references if necessary, but never delete, reorder or
        // silently omit a reference on a model change.
        for (const row of upload.original) {
          if (!row.key || expiredReferences.has(row.key) || referenceMetadata.has(row.key)) continue;
          try {
            const meta = await generationRequest(token, '/reference-images/'+encodeURIComponent(row.key.slice(10))+'/metadata');
            if (!current()) return;
            referenceMetadata.set(row.key, meta);
            row.bytes = meta.byteSize;
          } catch (error) {
            if (!current()) return;
            if (error.code !== 'REFERENCE_NOT_FOUND') throw error;
            expiredReferences.add(row.key);
          }
        }
        selectionNotice = pricingNotice = null;
        if (video()) {
          const before = [draft.mode, draft.resolution, draft.duration, draft.ratio].join('/');
          if (draft.reference) draft.mode = options.modes.find(m => m.reference)?.id;
          selectVideo(draft, options, referenceMetadata.get(draft.reference));
          if (before !== [draft.mode, draft.resolution, draft.duration, draft.ratio].join('/'))
            selectionNotice = {key: 'generation.modelDefaults', automatic: true};
        } else {
          parkSettings(draft, activeSettings.get(draft));
          const mode = modeFor(options, draft);
          const {settings, changes} = settingsForModel(draft, mode);
          Object.assign(draft, settings);
          activeSettings.set(draft, model.id + ':' + mode.id);
          if (changes.length) selectionNotice = {key: 'generation.modelDefaults', automatic: true};
        }
        modelSelectionRevision++;
        Object.assign(draft, {modelId: model.id, modelName: options.model.name});
        delete draft.requiresModelSelection;
        modelOptions.set(model.id, options);
        pricingFailed = false;
        refreshReferences();
      } catch (error) { if (current()) showToast(() => errorText(error, 'errors.parametersLoad')); }
      finally {
        if (switchingModel === controller) {
          const restoreFocus = current();
          switchingModel = null;
          renderParameterOptions();
          if (restoreFocus) document.querySelector('[data-parameter="model"]')?.focus({preventScroll: true});
        }
      }
    }

    window.addEventListener('focus', () => { if (state.loggedIn && ['generate', 'detail'].includes(state.page)) void loadGenerationOptions(); }, {signal: lifecycle.signal});
    listenDocument('visibilitychange', () => { if (!document.hidden && state.loggedIn && ['generate', 'detail'].includes(state.page)) void loadGenerationOptions(); });

    function taskPromptMeta(task) {
      if(task.mediaType==='video') {
        const p=task.videoParameters;
        return [task.modelName || t('video.model'),t('video.spec',{p0:t('video.mode.'+(p.materials?'materials':p.mode)),
          p1:task.aspectRatio,p2:task.resolution,p3:p.durationSeconds}),
          p.materials?t('refs.detail',{p0:p.materials.images,p1:p.materials.videos}):null,
          p.points?t('video.'+p.unit,{p0:p.points,p1:p.durationSeconds}):null,
          task.reservedPoints>0 && !['failed','rejected','cancelled','succeeded'].includes(task.status)
            ? t(task.status==='submitting'?'credits.estimate':'generation.reservedAmount',{p0:task.reservedPoints}):null
        ].filter(Boolean).join(' · ');
      }
      const params = { ...task, ...(task.hasImageParameters === false ? {} : task.imageParameters) };
      const spec = workSettings(params);
      const parts = [task.modelName || t('generation.historicModel'), spec.ratio, spec.resolution, spec.count];
      if (params.quality) parts.push(t('generation.short.quality') + ' ' + spec.quality);
      if (params.outputFormat) parts.push(t('generation.short.outputFormat') + ' ' + spec.outputFormat);
      if (Number.isFinite(task.reservedPoints) && task.reservedPoints > 0) {
        parts.push(t(task.status === 'submitting' ? 'credits.estimate' : 'generation.reservedAmount', {p0: task.reservedPoints}));
      }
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

    function currentUnconfirmed() {
      return [...unconfirmedSubmissions.values()].find(pending => pending.body.sessionId === state.currentSessionId) || null;
    }

    function updateSubmitState() {
      const content = Boolean(state.draft.prompt.trim() || state.draft.reference);
      const price = quoteState?.result?.price?.total;
      const short = Number.isSafeInteger(state.creditsRemaining) && Number.isSafeInteger(price) && state.creditsRemaining < price;
      const canTransfer = state.page === 'detail' && content;
      const quoteReady = quoteState?.result?.quoteId && Date.parse(quoteState.result.expiresAt) > Date.now();
      const blocked = Boolean(upload.pending || (video() && materialIssue(state.draft,currentMode)) || referenceImportRequest || state.draft.importFailed || switchingModel
        || promptComposing || promptUsage(state.draft, selectedOptions).over);
      document.getElementById('generateSubmit').disabled = submitting || (state.page !== 'detail' && (currentUnconfirmed() || !quoteReady || short))
        || blocked || (!content && !canTransfer);
    }

    function guestQuickDraft() { return state.page === 'detail' && !state.loggedIn; }

    function referenceHint() {
      if(video() && generationAvailable && !currentMode?.reference)return 'video.material';
      return referenceUploadHint({
        loaded: generationOptionsLoaded, failed: pricingFailed, generation: generationAvailable,
        reference: referenceImageAvailable, submitting: submitting || switchingModel,
        busy: upload.busy || Boolean(referenceImportRequest),
      });
    }

    function renderParameterOptions() {
      const control=document.querySelector('#generateRefStrip .reference-tally');
      if (control && !upload.editing) control.textContent=upload.original.length+'/'+(referenceLimits()?.max??upload.original.length);
      const sequential=currentMode?.execution==='sequential'?t('generation.sequential',{p0:state.draft.count}):'';
      const clip=video();
      const active=state.draft;
      const refError=quoteState?.error?.messageKey?.startsWith('errors.videoMaterial')?errorText(quoteState.error):'';
      materials.update(clip && state.page==='generate' && state.loggedIn ? {
        draft:active,limits:currentMode?.materials,upload:currentMode?.uploadEnabled,model:selectedOptions?.model,
        token:state.authToken,disabled:Boolean(submitting || switchingModel || currentUnconfirmed()),quoteError:refError,
        changed(caret) {
          if (state.draft!==active) return;
          const prompt=document.getElementById('generatePrompt');
          if (prompt.value!==active.prompt) {
            prompt.value=active.prompt;
            updatePromptLengthHint();
          }
          if (caret!=null) { prompt.focus(); prompt.setSelectionRange(caret,caret); }
          clearQuote();
          scheduleQuote({delay:120});
          renderParameterOptions();
        },
      } : undefined);
      const composer=document.getElementById('generateComposer');
      composer.classList.toggle('video-composer',clip);
      const amount=quoteState?.result?.price;
      const videoUnit=clip && amount?t('video.'+amount.unit,{p0:amount.points,p1:amount.durationSeconds}):'';
      const reuse=document.getElementById('videoReuse');
      reuse.classList.toggle('hidden',!clip||!currentMode?.reference||Boolean(state.draft.reference)||!pairedDrafts.get(state.draft)?.reference||upload.pending);
      reuse.disabled=Boolean(submitting||switchingModel);
      document.getElementById('generationTagPicker').classList.toggle('hidden',clip);
      document.getElementById('generatePrompt').placeholder=t(clip?'video.placeholder':'generation.promptPlaceholder');
      // These bindings keep the text tariff even when generating with references.
      const controls=clip && currentMode?.materials && choices.mode?.length===1 ? {...choices,mode:[]} : choices;
      picker.update(state.draft, controls, {
        typeDisabled:submitting||switchingModel||!state.loggedIn,allowVideo:state.page==='generate' && Boolean(videoCatalog?.total),
        videoRetry:state.page==='generate'&&!clip&&videoCatalogError,videoHint:t(state.page==='detail'?'video.switch':videoCatalogError?'video.noVideo':videoCatalog?'video.off':'common.loading'),
        followRatio:clip && Boolean(currentMode?.reference),
        pixels:quoteState?.result?.imageParameters?.size, actualRatio:quoteState?.result?.aspectRatio,
        unit:clip?videoUnit:quoteState?.result?.price ? t('generation.unitTimesCount',{p0:quoteState.result.price.points,p1:quoteState.result.price.count}) : '',
        limits:[referenceLimits()?(clip?videoRequirement(currentMode):referenceDescription(referenceLimits())):'',sequential].filter(Boolean).join(' · '),
        disabled: submitting || switchingModel || !generationAvailable,
        model: guestQuickDraft() && state.draft.modelName ? {name:state.draft.modelName} : displayedModel(),
        modelDisabled: submitting || switchingModel || upload.pending || referenceImportRequest || !generationOptionsLoaded || !directory?.total,
      });
      const label = document.getElementById('costLabel');
      const cost = guestQuickDraft() ? t('generation.signInToEstimate') : estimatedCostLabel();
      if (label.textContent !== cost) label.textContent = cost;
      const result = quoteState?.result;
      const details = document.getElementById('generationQuoteDetails');
      const detailText = clip && amount ? [videoUnit,t('credits.estimate',{p0:amount.total}),
        amount.promotion?t('generation.promotionApplied'):null,
        amount.materials?t('refs.detail',{p0:amount.materials.images,p1:amount.materials.videos}):null,
        currentMode?.reference?videoRequirement(currentMode):null].filter(Boolean).join(' · ') : result?.price ? [sequential,
        t('generation.referencesReview',{p0:result.referenceCount??referenceKeys(state.draft).length,p1:result.price.count}),
        result.imageParameters?.size && result.imageParameters.size!=='auto'?result.imageParameters.size.replace('x',' × ')+' px':null,
        t('generation.unitTimesCount', {p0: result.price.points, p1: result.price.count}),
        result.price.promotion ? t('generation.promotionApplied') : null,
        result.ratioSource==='first_reference'?t('generation.referencesQuoteSource',{p0:result.aspectRatio}):t('generation.effectiveRatio', {p0: displayValue(result.aspectRatio)})
      ].filter(Boolean).join(' · ') : '';
      details.classList.toggle('hidden', !detailText);
      if (!detailText) details.open = false;
      details.querySelector('p').textContent = detailText;
      const short = Number.isSafeInteger(state.creditsRemaining) && result?.price && state.creditsRemaining < result.price.total;
      const notice = document.getElementById('generationSelectionNotice');
      let message = '';
      if (state.page !== 'detail' && currentUnconfirmed()) message = t('errors.submissionUncertain');
      else if (clip && modelUnavailable)message=t('video.unavailable');
      else if (modelUnavailable) message = t('generation.chooseAnotherModel');
      else if (state.draft.requiresModelSelection && directory?.total) message = t('generation.historicChooseModel');
      else if (clip && selectedOptions && materialIssue(active,currentMode)) message=t(materialIssue(active,currentMode));
      else if (clip && refError) message=refError;
      else if(clip && selectedOptions && state.draft.reference && !currentMode?.reference)message=t('video.detach');
      else if(clip && currentMode?.reference && !state.draft.reference && !upload.pending)message=videoRequirement(currentMode);
      else if(clip && state.draft.reference && (invalidReferences() || !currentMode?.reference || quoteState?.error?.code==='INVALID_TASK'))message=t('video.notFit');
      else if (state.draft.reference && !currentMode?.reference && selectedOptions) message = t('generation.currentReferenceUnsupported');
      else if (invalidReferences() && !upload.pending) message=t('generation.referencesCheck');
      else if (['REFERENCE_NOT_FOUND', 'REFERENCE_INCOMPATIBLE'].includes(quoteState?.error?.code)) message = errorText(quoteState.error);
      else if (pricingNotice) message = result && pricingNotice.previousTotal != null && pricingNotice.previousTotal !== result.price.total
        ? t('generation.repriced', {p0: pricingNotice.previousTotal, p1: result.price.total}) : t(pricingNotice.key);
      else if (short) message = t('errors.insufficientCredits');
      else if (result?.missing?.includes('reference')) message = t('generation.referenceRequired');
      else if (result?.missing?.includes('ratio')) message=t('generation.chooseShape');
      else if (result?.ratioFromPrompt) message = t('generation.ratioFromPrompt', {p0: displayValue(result.aspectRatio)});
      else if (result?.ratioNotice) message = t(result.ratioNotice === 'conflicting' ? 'generation.ratioConflict' : 'generation.ratioUnsupported', {p0: displayValue(result.aspectRatio)});
      else if (selectionNotice) message = t(selectionNotice.key);
      if (sequential && result?.price && !message) message=sequential;
      notice.classList.toggle('hidden', !message);
      if (notice.textContent !== message) notice.textContent = message;
      const submit = document.getElementById('generateSubmit');
      const submitLabel = t(state.page === 'detail' ? 'generation.toStudio' : clip?'video.submit':'generation.submit');
      if(!submit.querySelector('span'))submit.appendChild(document.createElement('span'));
      submit.querySelector('span').textContent=clip?submitLabel:'';
      submit.title = submitLabel;
      submit.setAttribute('aria-label', submitLabel);
      document.getElementById('referenceImportError').classList.toggle('hidden', !state.draft.importFailed || upload.pending);
      document.getElementById('pricingRetry').classList.toggle('hidden', !pricingFailed && !quoteState?.error && !modelUnavailable);
      const button = document.getElementById('referenceUploadButton');
      const hint = guestQuickDraft() ? 'auth.signIn' : referenceHint();
      const unavailable = !guestQuickDraft() && hint !== 'generation.addReference';
      button.setAttribute('aria-disabled', String(unavailable));
      button.title = hint === 'generation.addReference' && referenceLimits()
        ? t(hint) + ' · ' + referenceDescription(referenceLimits()) : t(hint);
      if(clip && currentMode?.reference && !unavailable)button.title=videoRequirement(currentMode);
      button.classList.toggle('hidden',clip && !currentMode?.reference);
      button.setAttribute('aria-label', button.title);
      const field=document.getElementById('referenceFileInput');
      field.dataset.originalAccept??=field.accept;
      field.accept=clip ? (referenceLimits()?.formats||[]).join(',') : field.dataset.originalAccept;
      field.multiple=!clip;
      field.disabled=unavailable;
      updateSubmitState();
    }

    window.addEventListener('resize', () => {
      if (state.page === 'detail') syncDetailPromptToggle();
    }, { signal: lifecycle.signal });

    function updatePromptLengthHint() {
      const textarea = document.getElementById('generatePrompt');
      const hint = document.getElementById('promptLengthHint');
      if (!textarea || !hint) return;
      const { length, limit, limited, over } = promptUsage(state.draft, selectedOptions);
      textarea.setAttribute('aria-invalid', String(over));
      hint.classList.toggle('visible', limited || length > 0);
      hint.classList.toggle('model-limit', limited);
      hint.classList.toggle('over-limit', over);
      hint.textContent = over
        ? t('generation.promptTooLong', { p0: length, p1: limit, p2: length - limit })
        : t('generation.promptLength', { p0: length, p1: limit });
    }

    const generationFilterOptions = {
      mode: [{ value: 'all', labelKey: "generation.allModes", en: 'All models' }, { value: '通用模型', labelKey: "generation.generalModel", en: 'General model' }, { value: '写实模型', labelKey: "generation.realisticModel", en: 'Realistic model' }, { value: '动漫模型', labelKey: "generation.animeModel", en: 'Anime model' }],
      operation: [{ value: 'all', labelKey: "generation.allStatuses", en: 'All statuses' }, { value: '已完成', labelKey: "generation.completed", en: 'Completed' }, { value: '失败', labelKey: "generation.failed", en: 'Failed' }, { value: '待核对', labelKey: "generation.awaitingLabel", en: 'Checking results' }, { value: '生成中', labelKey: "generation.generating", en: 'Generating' }]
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
    // Keep the shared calendar logic. Size its shadow controls for this toolbar.
    const calendarStyle = document.createElement('style');
    calendarStyle.textContent = `
      .trigger, .apply, .input, .preset { min-height: 44px; }
      @media (max-width: 767px) {
        .input { font-size: 16px; }
        .popover { max-height: calc(100dvh - 96px); }
      }
      @media (max-height: 450px) and (min-width: 768px) and (max-width: 870px) {
        .trigger { justify-content: center; padding-inline: 5px; font-size: 13px; }
        .trigger .icon { display: none; }
      }
      @media (max-width: 560px) {
        .popover { bottom: calc(70px + env(safe-area-inset-bottom)); }
      }
    `;
    document.getElementById('generationTimeFilter').shadowRoot.append(calendarStyle);
    onLocaleChange(() => updatePromptLengthHint(), lifecycle.signal);
    onLocaleChange(locale => generationTimePicker.setLocale(locale.startsWith('en') ? 'en' : 'zh'), lifecycle.signal);

    function syncConversationLayout() {
      generationTimePicker.setDisabled(workspace.compact);
      closeGenerationMenu();
      if (!workspace.compact) conversations.close(false);
      if (state.page === 'generate') applyGenerationFilters();
    }
    workspace.onLayoutChange(syncConversationLayout);
    syncConversationLayout();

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
        const matches = workspace.compact || ((!filters.query || prompt.includes(filters.query.toLowerCase()))
          && matchesTime
          && (filters.mode === 'all' || task.dataset.mode === filters.mode)
          && (filters.operation === 'all' || task.dataset.operation === filters.operation));
        task.hidden = !matches;
        if (matches) visibleCount += 1;
      });
      document.querySelector('.generation-main')?.classList.toggle('has-single-task', tasks.length === 1);
      let empty = document.querySelector('#timeline .generation-empty');
      const emptySession = workspace.compact && state.currentSessionId && !tasks.length;
      if ((!tasks.length && !emptySession) || visibleCount) { empty?.remove(); return; }
      if (!empty) {
        empty = document.createElement('div');
        empty.className = 'generation-empty';
        document.getElementById('timeline').appendChild(empty);
      }
      bindText(empty, () => t(emptySession ? 'generation.noConversationTasks' : 'generation.noMatchingTasks'));
    }

    function closeGenerationMenu() {
      openGenerationMenu?.remove();
      openGenerationMenu = null;
      document.querySelectorAll('.generation-filter').forEach(button => {
        button.classList.remove('active');
        button.setAttribute('aria-expanded', 'false');
      });
    }

    function collapseGenerationSearch() {
      // Hidden desktop controls must not filter the phone's timeline.
      if (workspace.compact) return;
      document.getElementById('generationSearchControl').classList.remove('expanded');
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
      menu.setAttribute('aria-label', t('generation.status'));
      menu.setAttribute('role', 'menu');
      menu.style.top = `${rect.bottom + 6}px`;
      menu.style.maxHeight = `calc(100dvh - ${rect.bottom + (window.innerWidth <= 767 ? 80 : 16)}px)`;
      menu.style.overflowY = 'auto';
      menu.style.left = `${Math.max(8, rect.right - 160)}px`;
      menu.innerHTML = generationFilterOptions[key].map(option => `<button type="button" data-value="${option.value}" class="${state.generationFilters[key] === option.value ? 'active' : ''}">${generationOptionLabel(option)}</button>`).join('');
      menu.addEventListener('click', event => {
        const option = event.target.closest('button');
        if (!option) return;
        state.generationFilters[key] = option.dataset.value;
        button.querySelector('.filter-label').textContent = generationOptionLabel(generationFilterOptions[key].find(item => item.value === option.dataset.value));
        closeGenerationMenu();
        applyGenerationFilters();
        button.focus({ preventScroll: true });
      });
      const choices = [...menu.querySelectorAll('button')];
      for (const choice of choices) {
        choice.setAttribute('role', 'menuitemradio');
        choice.setAttribute('aria-checked', String(choice.classList.contains('active')));
      }
      menu.addEventListener('keydown', event => {
        if (event.key === 'Escape' || event.key === 'Tab') {
          closeGenerationMenu();
          button.focus({ preventScroll: true });
          event.stopPropagation();
          return;
        }
        const index = choices.indexOf(document.activeElement);
        const next = { ArrowDown: index + 1, ArrowUp: index - 1, Home: 0, End: choices.length - 1 }[event.key];
        if (Number.isInteger(next)) {
          event.preventDefault();
          choices[(next + choices.length) % choices.length].focus();
        }
      });
      document.body.appendChild(menu);
      openGenerationMenu = menu;
      button.classList.add('active');
      button.setAttribute('aria-expanded', 'true');
      menu.querySelector('.active')?.focus();
    }

    const starterPrompts = [
      { image: 'assets/inspiration/portrait-03.webp', key: 'generation.starter1' },
      { image: 'assets/inspiration/photography-08.webp', key: 'generation.starter2' },
      { image: 'assets/inspiration/design-04.webp', key: 'generation.starter3' }
    ];

    // Only parked drafts are kept here. A null key is the unsent new conversation.
    // The active draft and uploaded reference always belong to a single editor.
    const phoneDrafts = new Map();
    const phoneTaskChanges = new Set();
    function hasDraft(draft) {
      const blank = newGenerationDraft();
      return Object.keys(draft).some(key => draft[key] !== blank[key]);
    }

    function canStartConversation(draft) {
      const unsent = state.currentSessionId === null ? hasDraft(draft) : phoneDrafts.has(null);
      return !unsent || confirm(t('generation.discardDraft'));
    }

    function canSwitchConversation() {
      if (!workspace.compact || state.page !== 'generate' || !state.loggedIn) return false;
      if (submitting || upload.busy || referenceImportRequest) {
        showToast(() => t('generation.waitToSwitch'));
        return false;
      }
      if (upload.pending || state.draft.importFailed) {
        showToast(() => t('generation.refUploadFailed'));
        return false;
      }
      return true;
    }

    async function conversationSnapshot() {
      const token = state.authToken;
      picker.close();
      if (toast.textContent === t('generation.reopenConversations')) toast.classList.remove('show');
      await ensureHistory();
      if (!historyReady || state.authToken !== token || state.page !== 'generate') return null;
      const entries = [...document.querySelectorAll('.session-sidebar .session-row')].map(row => ({
        id: row.dataset.sessionId,
        title: row.dataset.title,
        updated: row.dataset.latestAt
      }));
      return { current: state.currentSessionId, entries, hasDraft: phoneDrafts.has(null) };
    }

    function selectConversation(id, fresh = false) {
      const previous = state.currentSessionId;
      if (id !== null && !sessionTimelines.has(id)) {
        showToast(() => t('errors.conversationUnavailable'));
        return;
      }
      if (id === previous && !fresh) return;
      if (fresh && !canStartConversation(state.draft)) return;
      if (id !== previous && hasDraft(state.draft)) phoneDrafts.set(previous, state.draft);
      const saved = !fresh && phoneDrafts.get(id);
      phoneDrafts.delete(id);
      workspace.close();
      if (id === null) {
        persistCurrentSession();
        renderNewConversationState();
      } else {
        loadSession(id);
        document.getElementById('timeline').scrollTop = 0;
      }
      state.draft = saved || newGenerationDraft();
      applyDraft();
      if (id === null && saved) workspace.open(false);
    }
    conversations.connect({ available: canSwitchConversation, load: conversationSnapshot, select: selectConversation });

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

    // Public pages and the wallet never need the private studio history.
    // A task link and the studio route can ask for it in the same turn.
    function ensureHistory(taskId) {
      if (!state.loggedIn) return;
      if (historyRequest) return historyRequest;
      if (historyReady && (!taskId || serverTasks.has(taskId))) return;
      historyReady = false;
      const request = restoreServerHistory().finally(() => {
        if (request === historyRequest) historyRequest = null;
      });
      historyRequest = request;
      return request;
    }

    function clearGenerationHistory() {
      conversations.close(false);
      clips.close();
      phoneDrafts.clear();
      phoneTaskChanges.clear();
      // A detail draft can only restore the previous composer within the same signed-in session.
      closeQuickComposer(true);
      upload.reset();
      generationOptionsRequest = null;
      generationOptionsLoaded = pricingFailed = referenceImageAvailable = generationAvailable = false;
      directory = selectedOptions = currentMode = videoCatalog = null;
      videoCatalogError=false;catalogEpoch++;
      modelOptions.clear();
      referenceMetadata.clear();
      organizer.close();
      expiredReferences.clear();
      temporaryReferences.clear();
      referencePreviewRequests.clear();
      for (const key of referencePreviewUrls.keys()) disposePreview(key);
      unconfirmedSubmissions.clear();
      switchingModel?.abort();
      switchingModel = null;
      modelUnavailable = false;
      clearQuote();
      if (state.pendingIntent?.type !== 'transfer') state.draft = newGenerationDraft();
      else if (referenceKeys(state.draft).length) setReferences(state.draft,[],true);
      applyDraft();
      personalHome?.reset();
      closeProfile(false);
      document.getElementById('profileIdentityForm').reset();
      for (const id of ['profileEmail', 'profileStatus', 'profileCreatedAt', 'profileIdentityMessage']) {
        bindText(document.getElementById(id), () => '');
      }
      rewards.close();
      accountCenter.reset();
      historyPanel.reset();
      paymentUi.reset();
      rechargeRedeem.close();
      taskRequests.clear();
      taskPolls.forEach(id => clearTimeout(id));
      taskPolls.clear();
      closeImagePreview();
      assetUrls.forEach(url => URL.revokeObjectURL(url));
      assetUrls.clear();
      assetTypes.clear();
      sessionTimelines.clear();
      serverTasks.clear();
      historyReady = false;
      historyRequest = null;
      document.querySelectorAll('.session-row').forEach(row => row.remove());
      sessionsStorageKey = '';
      renderNewConversationState();
    }

    async function readHistoryTasks(token) {
      const response = await fetch('/api/user/generation/tasks', { headers: { Authorization: `Bearer ${token}` } });
      if (token !== state.authToken || lifecycle.signal.aborted) return [];
      if (response.status === 401) { expireAccount(); return []; }
      if (!response.ok) throw new Error('History unavailable');
      return response.json();
    }

    async function restoreServerHistory() {
      const token = state.authToken;
      try {
      let saved;
      try { saved = JSON.parse(localStorage.getItem(sessionsStorageKey) || '[]'); } catch { saved = []; }
      try {
        if (Array.isArray(saved) && saved.length && !localStorage.getItem(`${sessionsStorageKey}:before-server-migration`)) {
          localStorage.setItem(`${sessionsStorageKey}:before-server-migration`, JSON.stringify(saved));
        }
      } catch { /* A full or disabled cache must not block reading server history. */ }
      const legacy = await legacyGroups(saved, () => readHistoryTasks(token));
      if (token !== state.authToken || lifecycle.signal.aborted) return;
      const sessionResponse = await fetch('/api/user/generation/sessions/restore', {
        method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, body: JSON.stringify(legacy)
      });
      if (token !== state.authToken || lifecycle.signal.aborted) return;
      if (sessionResponse.status === 401) return expireAccount();
      if (!sessionResponse.ok) throw new Error('Session history unavailable');
      const sessions = await sessionResponse.json();
      if (token !== state.authToken || lifecycle.signal.aborted) return;
      const tasks = tasksByConversation(await readHistoryTasks(token));
      if (token !== state.authToken || lifecycle.signal.aborted) return;
      const processingTaskIds = [];
      taskRequests.clear();
      taskPolls.forEach(clearTimeout); taskPolls.clear(); serverTasks.clear(); sessionTimelines.clear();
      document.querySelectorAll('.session-row').forEach(row => row.remove());
      const active = state.currentSessionId;
      for (const session of [...sessions].reverse()) {
        const row = createSessionRow(session.title, session.id);
        row.dataset.latestAt = session.latest_at;
        row.querySelector('.session-item').textContent = session.title;
        // A late history response must not reset a draft, upload or reference import.
        const timeline = document.createElement('div');
        for (const task of tasks.get(session.id) || []) {
          const article = document.createElement('article'); article.className = 'task'; article.dataset.taskId = task.id;
          article.innerHTML = '<time class="task-created-at"></time><div class="task-prompt"></div><div class="status-line"></div><div class="progress-bar"><span></span></div>';
          const processing = updateTaskStatus(task, article); timeline.append(article);
          if (processing) processingTaskIds.push({ taskId: task.id, sessionId: session.id });
        }
        addDateHeadings(timeline);
        sessionTimelines.set(session.id, timeline.innerHTML);
      }
      restoreUnconfirmedCards();
      historyReady = true;
      sortSessionRows();
      persistSessions();
      // A link from the profile can refresh an already open conversation.
      // Never save the previous DOM over the fresh timeline or mix its tasks
      // with a new conversation if the requested link is no longer available.
      if (active) {
        if (sessionTimelines.has(active)) displaySession(active);
        else renderNewConversationState();
      }
      window.lucide?.createIcons();
      // Refresh tasks that were still active when the page was reloaded.
      // Without this, the restored HTML kept the old “processing” label
      // forever because only newly submitted tasks started polling.
      for (const { taskId, sessionId } of processingTaskIds) {
        void pollGenerationTask(taskId, sessionId);
      }
      } catch (error) {
        if (token !== state.authToken || lifecycle.signal.aborted || document.getElementById('conversationDialog').open) return;
        showToast(() => t(workspace.compact ? 'generation.reopenConversations' : 'errors.historyLoad'));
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

    function renderNewConversationState({ keepEditor = false } = {}) {
      if (!keepEditor) {
        changeDraftContext();
        workspace.close();
      }
      state.currentSessionId = null;
      conversations.setTitle('');
      state.generationFilters = { query: '', time: 'all', timeFrom: '', timeTo: '', mode: 'all', operation: 'all' };
      generationTimePicker.setRange({ from: '', to: '' });
      document.getElementById('generationSearchInput').value = '';
      document.getElementById('generationSearchControl').classList.remove('expanded');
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

    function createSessionRow(prompt, sessionId) {
      const normalized = prompt.replace(/\s+/g, ' ').trim() || (t("generation.referenceCreation"));
      const limit = 14;
      const characters = [...normalized];
      const name = characters.length > limit ? `${characters.slice(0, limit).join('')}…` : normalized;
      const row = document.createElement('div');
      row.className = 'session-row';
      row.dataset.sessionId = sessionId;
      row.dataset.title = prompt;
      row.dataset.latestAt = new Date().toISOString();
      row.innerHTML = `<span class="session-thumb hidden"><img alt=""></span><button class="session-item" type="button"></button><button class="icon-btn session-rename" type="button"><i data-lucide="pencil" aria-hidden="true"></i></button><button class="icon-btn session-delete" type="button"><i data-lucide="trash-2" aria-hidden="true"></i></button>`;
      row.querySelector('.session-item').textContent = name;
      bindAttr(row.querySelector('.session-rename'), 'aria-label', () => `${t("common.rename")} ${name}`);
      bindAttr(row.querySelector('.session-delete'), 'aria-label', () => `${t("common.delete")} ${name}`);
      document.querySelector('.session-label').insertAdjacentElement('afterend', row);
      return row;
    }

    function createSessionFromPrompt(prompt, sessionId) {
      changeDraftContext();
      document.querySelectorAll('.session-row').forEach(item => item.classList.remove('active'));
      const row = createSessionRow(prompt, sessionId);
      row.classList.add('active');
      row.dataset.localOnly = 'true';
      row.dataset.title = [...prompt.trim()].slice(0, 40).join('');
      conversations.setTitle(row.dataset.title);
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
      displaySession(sessionId);
    }

    function displaySession(sessionId) {
      state.currentSessionId = sessionId;
      document.querySelectorAll('.session-row').forEach(row => row.classList.toggle('active', row.dataset.sessionId === sessionId));
      conversations.setTitle(document.querySelector('.session-row.active')?.dataset.title || '');
      document.querySelector('.generation-main').classList.remove('is-empty');
      document.getElementById('timeline').innerHTML = sessionTimelines.get(sessionId);
      refreshMessages(document.getElementById('timeline'));
      addDateHeadings(document.getElementById('timeline'));
      for (const node of document.querySelectorAll('#timeline [data-task-id]')) {
        const task = serverTasks.get(node.dataset.taskId);
        if (task) updateTaskStatus(task, node);
        else if (node.dataset.submission) submissionCard.bindSettings(node, taskPromptMeta);
      }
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
      const revision = Symbol();
      taskRequests.set(taskId, revision);
      const current = () => token === state.authToken && taskRequests.get(taskId) === revision
        && !lifecycle.signal.aborted && sessionTimelines.has(generationSessionId);
      try {
        const response = await fetch(`/api/user/generation/tasks/${taskId}`, {
          headers: { Authorization: `Bearer ${state.authToken}` }
        });
        if (!current() || response.status === 404) return;
        if (response.status === 401) return expireAccount();
        if (!response.ok) throw new UiError("errors.taskStatus");
        const task = await response.json();
        if (!current()) return;
        const host = state.currentSessionId === generationSessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== generationSessionId) host.innerHTML = sessionTimelines.get(generationSessionId) || '';
        const article = host.querySelector(`[data-task-id="${taskId}"]`);
        if (!article) return;
        const priorStatus = serverTasks.get(taskId)?.status;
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
        if (!current()) return;
        if (processing) {
          const remaining = Date.parse(task.reconciliationDeadline) - Date.now();
          const delay = task.status !== 'reconciliation_required' ? 5000
            : !Number.isFinite(remaining) ? 60000
            : remaining > 0 ? Math.min(30000, remaining + 2000) : remaining > -30000 ? 4000 : 30000;
          taskPolls.set(taskId, setTimeout(() => pollGenerationTask(taskId, generationSessionId), delay));
        } else if (priorStatus !== task.status) {
          if (task.status === 'succeeded' || task.status === 'partially_succeeded') personalHome.refreshCreations();
          await refreshBalance();
        }
      } catch (error) {
        if (!current()) return;
        showToast(() => t("errors.taskStatusRetry"));
        taskPolls.set(taskId, setTimeout(() => pollGenerationTask(taskId, generationSessionId), 5000));
      } finally {
        if (taskRequests.get(taskId) === revision) taskRequests.delete(taskId);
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
        const status = article.querySelector('.status-line');
        const statusKeys = {
          queued: 'generation.queued',
          running: 'generation.running',
          reviewing: 'generation.reviewing',
          succeeded: 'generation.completedCredits',
          partially_succeeded: 'generation.partialCredits',
          failed: 'generation.failedReleased',
          rejected: 'generation.rejectedReleased',
          cancelled: 'generation.cancelledReleased',
          reconciliation_required: 'generation.awaitingResult'
        };
        const stateKey = typeof task.status === 'string' && Object.hasOwn(statusKeys, task.status) ? task.status : 'unknown';
        const processing = ['queued', 'running', 'reviewing'].includes(stateKey);
        const succeeded = ['succeeded', 'partially_succeeded'].includes(stateKey);
        const failed = ['failed', 'rejected', 'cancelled'].includes(stateKey);
        const uncertain = !processing && !succeeded && !failed;
        const icon = processing ? 'loader-circle' : succeeded ? 'circle-check' : failed ? 'circle-x' : 'info';
        const checking = stateKey === 'reconciliation_required'
          && Number.isSafeInteger(task.reservedPoints) && task.reservedPoints > 0;
        let message = statusKeys[stateKey] || 'generation.statusUnknown';
        let params = succeeded ? { p0: task.chargedPoints } : {};
        if (checking) {
          const until = Date.parse(task.reconciliationDeadline);
          params = { p0: task.reservedPoints };
          if (task.units?.length) message='generation.checkUnit';
          else if (!Number.isFinite(until)) message = 'generation.checkManually';
          else if (until <= Date.now()) message = 'generation.checkDelayed';
          else {
            message = 'generation.checkDue';
            const today = new Date(until).toDateString() === new Date().toDateString();
            params.p1 = new Date(until).toLocaleString(getLocale(), {
              ...(!today ? { month:'short', day:'numeric' } : {}), hour:'2-digit', minute:'2-digit'
            });
          }
        } else if (stateKey === 'failed' && Number.isSafeInteger(task.releasedPoints)) {
          message = task.releasedPoints > 0 ? 'generation.failedAmount' : 'generation.failedCheckHistory';
          params = { p0: task.releasedPoints };
        } else if (stateKey === 'partially_succeeded' && Number.isSafeInteger(task.releasedPoints) && task.releasedPoints > 0) {
          message = 'generation.partialAmounts';
          params.p1 = task.releasedPoints;
        }
        const clip=task.mediaType==='video';
        if(clip) {
          if(checking){message='video.checking'; params={p0:task.reservedPoints,p1:task.id};}
          else if(failed && Number.isSafeInteger(task.releasedPoints)){
            message=stateKey==='rejected'?'video.rejected':'video.failed';
            params={p0:task.releasedPoints};
          } else if(stateKey==='queued')message='video.queued';
          else if(stateKey==='running')message=task.videoStage==='saving'?'video.saving':'video.making';
          else if(stateKey==='reviewing')message='video.review';
          else if(succeeded)message='video.done';
        }
        const restoreFocus = article.contains?.(document.activeElement) && document.activeElement?.dataset?.taskAction === 'check';
        status.innerHTML = `<i data-lucide="${icon}" aria-hidden="true"></i>${h(message, params)}`
          + (checking ? `<button type="button" class="task-check" data-task-action="check">${h('common.refresh')}</button>` : '');
        article.querySelector('.image-units')?.remove();
        if (task.units?.length) {
          const units=document.createElement('div');
          units.className='image-units';
          units.setAttribute('aria-label',t('generation.unitProgress'));
          task.units.forEach((stage,index)=>{
            const item=document.createElement('span');
            item.textContent=(index+1)+' · '+t('generation.unit.'+stage);
            item.dataset.state=stage;
            units.append(item);
          });
          status.after(units);
        }
        status.classList.toggle('processing', processing);
        status.classList.toggle('error', failed);
        status.classList.toggle('uncertain', uncertain);
        article.dataset.status = stateKey;
        article.dataset.operation = processing ? '生成中' : succeeded ? '已完成' : failed ? '失败' : '待核对';
        article.querySelector('.task-actions')?.remove();
        if (!processing || clip) {
          article.querySelectorAll('.progress-bar,.progress-meta,.progress-percent,.generation-placeholders').forEach(node => node.remove());
        }
        if (clip) {
          const active=stateKey==='running' || stateKey==='queued';
          status.classList.toggle('processing', active);
          if (!active) article.querySelector('.clip-progress')?.remove();
          else updateClipProgress(article,task.aspectRatio,message);
        }
        // An unconfirmed result must not imply a refund, a completed task or a safe retry.
        if (uncertain) {
          if (restoreFocus) status.querySelector('[data-task-action="check"]')?.focus({ preventScroll: true });
          return checking;
        }
        if (!processing) {
          const actions = document.createElement('div');
          actions.className = 'task-actions';
          actions.innerHTML = `<button type="button" data-task-action="edit"><i data-lucide="square-pen" aria-hidden="true"></i><span>${h("generation.editAgain")}</span></button><button type="button" data-task-action="retry"><i data-lucide="refresh-cw" aria-hidden="true"></i><span>${h("generation.retry")}</span></button><button type="button" data-task-action="delete"><i data-lucide="trash-2" aria-hidden="true"></i><span>${h("common.delete")}</span></button>`;
          if(clip)actions.querySelector('[data-task-action="retry"]').remove();
          if (succeeded) {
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
          if (restoreFocus) actions.querySelector('button')?.focus({ preventScroll: true });
        } else if(!clip) {
          // The provider does not report per-image progress. Cap the activity indicator while waiting.
          const percent = Math.min(75, Math.max(8, Math.floor((Date.now() - new Date(task.createdAt).getTime()) / 12000)));
          const progress = article.querySelector('.progress-bar');
          if (progress) progress.dataset.state = 'processing';
          const percentNode = article.querySelector('.progress-percent');
          if (percentNode) percentNode.textContent = `${percent}%`;
          let placeholders = article.querySelector('.generation-placeholders');
          if (!placeholders) { placeholders = document.createElement('div'); placeholders.className = 'generation-placeholders'; article.append(placeholders); }
          const count = Math.max(1, Number(task.imageCount || 1));
          placeholders.className = 'generation-placeholders';
          placeholders.style.setProperty('--task-ratio', cssAspectRatio(task.aspectRatio));
          applyResultPreviewLayout(placeholders, task.aspectRatio);
          placeholders.innerHTML = Array.from({ length: count }, (_, index) => `<div class="generation-placeholder" style="--delay:${index * 120}ms"><span>${percent}%</span></div>`).join('');
        }
        return processing;
    }

    function updateClipProgress(article, ratio, message) {
      let frame=article.querySelector('.clip-progress');
      if (!frame) {
        frame=document.createElement('div');
        frame.className='clip-progress';
        frame.setAttribute('aria-hidden','true');
        frame.innerHTML='<span><i data-lucide="clapperboard"></i><strong></strong></span>';
        article.append(frame);
      }
      frame.style.aspectRatio=cssAspectRatio(ratio);
      frame.classList.toggle('portrait',ratio==='9:16');
      frame.querySelector('strong').textContent=t(message);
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
        if(asset.media_type==='video') {
          if(!asset.downloadable)continue;
          panel.classList.add('clip-assets');
          const play=document.createElement('button');
          play.type='button';
          play.className='clip-preview';
          play.innerHTML='<span class="clip-overlay"><i data-lucide="play" aria-hidden="true"></i>'+h('video.play')+'</span>';
          const download=document.createElement('button');
          download.className='action-btn clip-download';
          download.type='button';
          download.innerHTML='<i data-lucide="download" aria-hidden="true"></i>'+h('video.download');
          play.onclick=()=>clips.open(asset.id,asset.byte_size);
          download.onclick=()=>clips.open(asset.id,asset.byte_size,true);
          const frame=document.createElement('div');
          frame.className='clip-frame';
          frame.append(play);
          card.append(frame,download);
          clips.attach(frame,{assetId:asset.id,byteSize:asset.byte_size});
          panel.append(card);
          let cover=assetUrls.get(asset.id);
          if(!cover) {
            try {
              const r=await fetch('/api/user/generation/assets/'+encodeURIComponent(asset.id)+'/cover',
                {cache:'no-store',headers:{Authorization:'Bearer '+token}});
              if(!r.ok)continue;
              const blob=await r.blob();
              if(token!==state.authToken || lifecycle.signal.aborted)return;
              cover=assetUrls.get(asset.id) || URL.createObjectURL(blob);
              assetUrls.set(asset.id,cover);
            } catch {continue;}
          }
          const poster=document.createElement('img');
          poster.alt='';poster.src=cover;
          play.prepend(poster);
          continue;
        }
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
      if (referenceImportRequest || upload.pending) return;
      const context = draftContextVersion;
      const draft = state.draft;
      delete draft.importFailed;
      const current = () => context === draftContextVersion && draft === state.draft;
      const pending = (async () => {
        // Wait for this work's model, not the previous composer's cached capabilities.
        if (!await loadGenerationOptions()) throw new Error('Options unavailable');
        if (!current()) return;
        if (!referenceImageAvailable) throw new UiError('generation.referenceCapabilityUnavailable');
        const response = await window.fetch(source);
        if (!response.ok) throw new Error('Image unavailable');
        const blob = await response.blob();
        const type = await imageMime(blob);
        if (!current()) return;
        const added=upload.upload(new File([blob], 'inspiration-reference.' + imageExtension(type), { type }));
        if (added===false) throw new UiError('generation.referencesCheck');
        if (!upload.pending && !draft.reference) throw new Error('Image not imported');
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
          scheduleQuote();
          renderParameterOptions();
        }
      }
    }
    function pendingStorageKey() {
      return state.userId ? 'dream-space-pending-submissions:' + state.userId : null;
    }

    function storeUnconfirmed() {
      const key = pendingStorageKey();
      if (!key) return;
      try {
        if (!unconfirmedSubmissions.size) sessionStorage.removeItem(key);
        else sessionStorage.setItem(key, JSON.stringify([...unconfirmedSubmissions.values()]));
      } catch { /* A tab without storage can still retry while open. */ }
    }

    function readUnconfirmed() {
      try {
        const values = JSON.parse(sessionStorage.getItem(pendingStorageKey()) || '[]');
        for (const pending of values) {
          if (/^pending-[0-9a-f-]{36}$/i.test(pending.localTaskId) && /^[0-9a-f-]{36}$/i.test(pending.idempotencyKey)
            && /^[0-9a-f-]{36}$/i.test(pending.body?.sessionId) && typeof pending.body.prompt === 'string'
            && !unconfirmedSubmissions.has(pending.localTaskId)) unconfirmedSubmissions.set(pending.localTaskId, pending);
        }
      } catch { /* Ignore invalid or unavailable tab storage. */ }
    }

    function pendingCard(pending) {
      const { localTaskId, body, draft, createdAt } = pending;
      const article = document.createElement('article');
      article.className = 'task';
      article.dataset.taskId = localTaskId;
      article.dataset.time = 'today';
      article.dataset.createdAt = createdAt;
      article.dataset.mode = '通用模型';
      article.dataset.operation = '生成中';
      article.innerHTML = '<div class="task-prompt"><span class="task-prompt-text"></span><span class="task-params"></span></div>'
        + '<div class="status-line processing" role="status"></div><div class="progress-bar"><span></span></div>';
      if(body.mediaType==='video'){
        article.querySelector('.progress-bar')?.remove();
        updateClipProgress(article,body.aspectRatio,'video.submitting');
      }
      const promptNode = article.querySelector('.task-prompt-text');
      promptNode.dataset.fullPrompt = body.prompt;
      promptNode.textContent = body.prompt;
      bindText(article.querySelector('.task-params'), () => taskPromptMeta({
        aspectRatio: draft.ratio, resolution: draft.resolution, imageCount: draft.count,
        modelId: body.modelId, modelName: draft.modelName, imageParameters: draft,
        mediaType:body.mediaType,videoParameters:draft.videoParameters || {mode:body.mode,durationSeconds:body.durationSeconds},
        reservedPoints: draft.quotedPoints, status: 'submitting',
      }));
      bindText(article.querySelector('.status-line'), () => t(body.mediaType==='video'?'video.submitting':'generation.submitting'));
      updateTaskPromptLayout(article.querySelector('.task-prompt'));
      return article;
    }

    function restoreUnconfirmedCards() {
      readUnconfirmed();
      const accepted = new Set([...serverTasks.values()].map(task => task.quoteId).filter(Boolean));
      for (const pending of unconfirmedSubmissions.values()) {
        if (accepted.has(pending.body.quoteId)) {
          unconfirmedSubmissions.delete(pending.localTaskId);
          continue;
        }
        const id = pending.body.sessionId;
        if (!sessionTimelines.has(id)) {
          const row = createSessionRow(pending.body.prompt, id);
          row.dataset.localOnly = 'true';
          sessionTimelines.set(id, '');
        }
        const host = document.createElement('div');
        host.innerHTML = sessionTimelines.get(id);
        if (host.querySelector('[data-task-id="' + pending.localTaskId + '"]')) continue;
        const article = pendingCard(pending);
        host.append(article);
        submissionCard.showIssue(article, pending.draft, null, taskPromptMeta);
        sessionTimelines.set(id, host.innerHTML);
      }
      storeUnconfirmed();
    }

    async function submitGeneration() {
      if (submitting || switchingModel) return;
      // Resolve an unacknowledged POST using the exact original payload and key.
      const previous = currentUnconfirmed();
      if (previous) return sendSubmission(previous);
      if (upload.busy || referenceImportRequest) { showToast(() => t('generation.referenceUploadInProgress')); return; }
      if (!upload.pending && invalidReferences()) return showToast(() => t('generation.referencesCheck'));
      if (upload.pending || state.draft.importFailed) { showToast(() => t('generation.refUploadFailed')); return; }
      if (!historyReady) {
        const hint = workspace.compact ? (historyRequest ? 'common.loading' : 'generation.reopenConversations') : 'errors.historyNotReady';
        showToast(() => t(hint));
        return;
      }
      const quote = quoteState?.result;
      const input = quoteInput(state.draft, selectedOptions, currentMode, t('generation.referencePrompt'));
      if (!input || !quote?.quoteId || quoteState.signature !== JSON.stringify(input) || Date.parse(quote.expiresAt) <= Date.now()) {
        scheduleQuote({force: true, delay: 0}); renderParameterOptions(); return;
      }
      if (Number.isSafeInteger(state.creditsRemaining) && state.creditsRemaining < quote.price.total) return;
      const draft = state.draft;
      const orderInput=input.mediaType==='video'?videoOrder(input,quote):input;
      if (!orderInput) {
        clearQuote();scheduleQuote({delay:0});renderParameterOptions();
        return;
      }
      if(input.mediaType==='video' && (pricingNotice || (selectionNotice && !selectionNotice.automatic))) {
        const message=pricingNotice?.previousTotal!=null && pricingNotice.previousTotal!==quote.price.total
          ?t('generation.repriced',{p0:pricingNotice.previousTotal,p1:quote.price.total}):t(pricingNotice?.key||selectionNotice.key);
        const spec=t('video.spec',{p0:t('video.mode.'+input.mode),p1:input.aspectRatio,p2:input.resolution,p3:input.durationSeconds});
        if(!confirm(t('video.reconfirm',{p0:message,p1:spec,p2:quote.price.total})))return;
        selectionNotice=null;
      }
      if (workspace.compact && draft.sourceTaskId) {
        if (phoneTaskChanges.has(draft.sourceTaskId)) return showToast(() => t('generation.updatingTask'));
        if (!serverTasks.has(draft.sourceTaskId)) return showToast(() => t('generation.sourceDeleted'));
      }
      const existingSession = state.currentSessionId;
      const generationSessionId = existingSession || newGenerationId();
      const idempotencyKey = newGenerationId();
      if (!generationSessionId || !idempotencyKey) return showToast(() => t('generation.browserUnavailable'));
      const finishEditing = workspace.onAccepted();
      if (!existingSession) createSessionFromPrompt(input.prompt, generationSessionId);
      const tags = generationTagIds(draft.tags || []);
      const body = input.mediaType==='video'?{...orderInput,sessionId:generationSessionId,quoteId:quote.quoteId,
        privateContent:Boolean(draft.privateContent), sourceTaskId:draft.sourceTaskId || null}:{ ...input, sessionId: generationSessionId, quoteId: quote.quoteId,
        privateContent: Boolean(draft.privateContent), sourceTaskId: draft.sourceTaskId || null,
        ...(tags.length ? {tagIds: tags} : {}),
      };
      const pending = {localTaskId: 'pending-' + idempotencyKey, idempotencyKey, body, createdAt: new Date().toISOString(),
        draft: {mediaType:input.mediaType,mode:input.mode,duration:input.durationSeconds,videoParameters:quote.videoParameters,ratio: quote.aspectRatio, resolution: quote.resolution, count: input.imageCount, quality: input.quality,
          outputFormat: quote.imageParameters?.outputFormat ?? input.outputFormat, modelId: body.modelId, modelName: selectedOptions.model.name, quotedPoints: quote.price.total}};
      const article = pendingCard(pending);
      document.getElementById('timeline').appendChild(article);
      persistCurrentSession();
      article.scrollIntoView({behavior: 'smooth', block: 'center'});
      unconfirmedSubmissions.set(pending.localTaskId, pending);
      storeUnconfirmed();
      pricingNotice = null;
      const edit = JSON.stringify(draft);
      await sendSubmission(pending, {draft, edit, context: draftContextVersion, finishEditing});
    }

    async function sendSubmission(pending, edit = null) {
      const {localTaskId, idempotencyKey, body, draft} = pending;
      const generationSessionId = body.sessionId;
      const token = state.authToken;
      if (!token || submitting || !unconfirmedSubmissions.has(localTaskId)) return;
      const present = () => token === state.authToken && sessionTimelines.has(generationSessionId);
      const currentSession = () => state.page === 'generate' && state.currentSessionId === generationSessionId;
      const sameEdit = () => currentSession() && edit?.draft === state.draft && edit.context === draftContextVersion
        && edit.edit === JSON.stringify(state.draft);
      const hostFor = () => {
        if (state.currentSessionId === generationSessionId) return document.getElementById('timeline');
        const host = document.createElement('div'); host.innerHTML = sessionTimelines.get(generationSessionId) || ''; return host;
      };
      const host = hostFor();
      const target = host.querySelector('[data-task-id="' + localTaskId + '"]');
      const check = target?.querySelector('[data-submission-action="check"]');
      if (check) check.disabled = true;
      submitting = true;
      renderParameterOptions();
      let acceptedId;
      function reportIssue(reason) {
        if (!present()) return;
        const host = hostFor();
        const target = host.querySelector('[data-task-id="' + localTaskId + '"]');
        if (target) submissionCard.showIssue(target, draft, reason, taskPromptMeta);
        if (state.currentSessionId !== generationSessionId) sessionTimelines.set(generationSessionId, host.innerHTML);
        showToast(() => t(reason ? 'generation.noReservation' : 'errors.submissionUncertain'));
        if (target?.isConnected) window.lucide?.createIcons();
      }
      try {
        const response = await fetch('/api/user/generation/tasks', {
          method: 'POST', signal: lifecycle.signal,
          headers: {Authorization: 'Bearer ' + token, 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey},
          body: JSON.stringify(body),
        });
        const result = await response.json().catch(() => null);
        if (!present()) return;
        if (!response.ok || typeof result?.id !== 'string' || !result.id.trim()) {
          const reason = submissionCard.rejection(response.status, result);
          if (reason && (edit || response.status !== 401)) {
            unconfirmedSubmissions.delete(localTaskId);
            storeUnconfirmed();
            if (['PRICING_CHANGED', 'MODEL_CHANGED', 'MODEL_UNAVAILABLE', 'QUOTE_EXPIRED', 'QUOTE_MISMATCH', 'QUOTE_USED', 'REFERENCE_NOT_FOUND', 'REFERENCE_INCOMPATIBLE'].includes(result.code)
                && currentSession()) {
              if (sameEdit()) pricingNotice = {key: reason.messageKey, previousTotal: draft.quotedPoints};
              clearQuote();
              void loadGenerationOptions({reprice: true});
            }
            reportIssue(reason);
          } else reportIssue(null);
          return;
        }
        acceptedId = result.id;
        if (quoteState?.result?.quoteId === body.quoteId) clearQuote();
        unconfirmedSubmissions.delete(localTaskId);
        storeUnconfirmed();
        const host = hostFor();
        const target = host.querySelector('[data-task-id="' + localTaskId + '"]');
        const existing = host.querySelector('[data-task-id="' + result.id + '"]');
        let article = existing || target;
        if (existing && target) target.remove();
        if (!article) { article = pendingCard(pending); host.append(article); }
        article.dataset.taskId = result.id;
        delete article.dataset.submission;
        updateTaskStatus(result, article);
        if (article.isConnected) window.lucide?.createIcons();
        addDateHeadings(host);
        sessionTimelines.set(generationSessionId, host.innerHTML);
        const row = document.querySelector('[data-session-id="' + generationSessionId + '"]');
        if (row) { delete row.dataset.localOnly; row.dataset.latestAt = result.createdAt; }
        sortSessionRows();
        void refreshBalance();
        persistCurrentSession();
        showToast(() => t('generation.taskQueued'));
        if (sameEdit()) edit.finishEditing?.();
        void pollGenerationTask(result.id, generationSessionId);
      } catch {
        if (!present()) return;
        if (acceptedId) { showToast(() => t('generation.statusUnknown')); void pollGenerationTask(acceptedId, generationSessionId); }
        else reportIssue(null);
      } finally {
        submitting = false;
        scheduleQuote();
        renderParameterOptions();
        if (token === state.authToken) { persistCurrentSession(); applyGenerationFilters(); }
      }
    }

    document.querySelectorAll('[data-route]').forEach(button => button.addEventListener('click', () => {
      if (button.dataset.route === 'login' && state.loggedIn) return showToast(() => t("auth.alreadySignedIn"));
      route(button.dataset.route, { source: button });
    }));
    function editInspirationSearch(event) {
      filters.tag = null;
      filters.query = searchInput.value;
      document.getElementById('searchClear').classList.toggle('hidden', !filters.query);
      searchPanel.classList.remove('hidden');
      discovery.schedule(filters, composingSearch || event.isComposing);
    }
    function openSearchPanel() {
      if (!searchPanel.classList.contains('hidden')) return;
      renderSearchHistory();
      searchPanel.classList.remove('hidden');
      void discovery.suggest(filters);
    }
    searchInput.addEventListener('compositionstart', () => {
      composingSearch = true;
      discovery.schedule(filters, true);
    });
    searchInput.addEventListener('compositionend', event => {
      composingSearch = false;
      editInspirationSearch(event);
    });
    searchInput.addEventListener('input', editInspirationSearch);
    searchInput.addEventListener('focus', openSearchPanel);
    searchInput.addEventListener('click', openSearchPanel);
    searchWrap.addEventListener('focusout', event => {
      if (!searchWrap.contains(event.relatedTarget)) closeSearchPanel();
    });
    searchWrap.addEventListener('keydown', event => {
      if (event.isComposing || composingSearch || event.keyCode === 229) return;
      if (event.key === 'Enter' && event.target === searchInput) {
        event.preventDefault();
        if (!filters.tag) commitInspirationSearch(searchInput.value);
        else {
          closeSearchPanel();
          if (workspace.compact) searchInput.blur();
        }
      }
      if (event.key === 'Escape') {
        event.preventDefault();
        if (!workspace.compact) searchInput.focus({ preventScroll: true });
        closeSearchPanel();
        if (workspace.compact) event.target.blur();
      }
    });
    searchPanel.addEventListener('click', event => event.stopPropagation());
    document.getElementById('searchHistoryClear').addEventListener('click', () => {
      searchHistory = [];
      saveSearchHistory();
      renderSearchHistory();
    });
    document.getElementById('searchClear').addEventListener('click', () => {
      updateInspirationSearch('');
      searchInput.focus({ preventScroll: true });
      searchPanel.classList.remove('hidden');
      void discovery.suggest(filters);
      void discovery.load(filters);
    });
    document.querySelectorAll('.inspiration-category').forEach(button => button.addEventListener('click', () => {
      if (filters.category === button.dataset.category) return;
      syncInspirationCategory(button.dataset.category);
      void discovery.load(filters);
    }));
    document.getElementById('inspirationLoadMore').addEventListener('click', () => void discovery.load(filters, { more: true }));
    document.getElementById('inspirationRetry').addEventListener('click', () => {
      if (discovery.feed.failed) void discovery.load(filters, { more: Boolean(discovery.feed.cursor) });
    });
    document.getElementById('resetSearch').addEventListener('click', () => {
      updateInspirationSearch('');
      syncInspirationCategory('recommended');
      document.querySelector('.inspiration-category.active').focus({ preventScroll: true });
      void discovery.load(filters);
    });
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
    const promptField = document.getElementById('generatePrompt');
    promptField.addEventListener('compositionstart', () => { promptComposing = true; clearQuote(); renderParameterOptions(); });
    promptField.addEventListener('compositionend', () => {
      promptComposing = false; state.draft.prompt = promptField.value; updatePromptLengthHint(); scheduleTagSearch(); scheduleQuote(); renderParameterOptions();
    });
    promptField.addEventListener('input', event => {
      state.draft.prompt = promptField.value;
      if (!event.isComposing && !promptComposing) scheduleTagSearch();
      scheduleQuote();
      renderParameterOptions();
      updatePromptLengthHint();
    });
    promptField.addEventListener('click', scheduleTagSearch);
    promptField.addEventListener('keyup', event => {
      if (['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) scheduleTagSearch();
    });
    promptField.addEventListener('keydown', event => {
      if (event.isComposing || promptComposing) return;
      if (event.key === 'Escape' && !tagMenu.classList.contains('hidden')) { event.preventDefault(); closeTagMenu(); return; }
      if (event.key === 'ArrowDown' && !tagMenu.classList.contains('hidden')) {
        const first = tagMenu.querySelector('.generation-tag-option:not(:disabled)');
        if (first) { event.preventDefault(); first.focus(); }
      }
    });
    promptField.addEventListener('paste', event => {
      const images = pastedImages(event.clipboardData);
      if (!images.length) return; // Preserve native text editing, selection and undo.
      event.preventDefault();
      if (canSelectReference()) upload.upload(images);
    });
    document.getElementById('generateComposer').addEventListener('click', event => {
      const removeTag = event.target.closest('[data-remove-tag]');
      if (removeTag && !submitting) {
        state.draft.tags = (state.draft.tags || []).filter(tag => tag.id !== removeTag.dataset.removeTag);
        renderGenerationTags();
        updateSubmitState();
      }
    });
    document.getElementById('generateSubmit').addEventListener('click', () =>
      state.page === 'detail' ? submitDetailGeneration() : submitGeneration());
    document.getElementById('importRetry').addEventListener('click', () => {
      if (state.draft.importFailed) void importPublicReference(state.draft.importFailed);
    });
    document.getElementById('importCancel').addEventListener('click', () => {
      delete state.draft.importFailed;
      scheduleQuote();
      renderParameterOptions();
      document.getElementById('generatePrompt').focus();
    });
    document.getElementById('pricingRetry').addEventListener('click', () => {
      quoteRefreshAttempt = null;
      if (pricingFailed || modelUnavailable || ['MODEL_CHANGED','MODEL_UNAVAILABLE'].includes(quoteState?.error?.code)) void loadGenerationOptions({reprice: true});
      else { scheduleQuote({force: true, delay: 0}); renderParameterOptions(); }
    });
    document.getElementById('videoReuse').addEventListener('click',async()=>{
      const draft=state.draft, key=pairedDrafts.get(draft)?.reference;
      const mode=currentMode;
      if(!video() || !key || !mode?.reference || draft.reference || upload.pending || !confirm(t('video.confirmReuse')))return;
      try {
        const meta=await generationRequest(state.authToken,'/reference-images/'+encodeURIComponent(key.slice(10))+'/metadata?mediaType=video');
        if(draft!==state.draft || mode!==currentMode || draft.reference || upload.pending || submitting)return;
        if(!videoRatio(meta,mode.reference))return showToast(()=>t('video.notFit'));
        referenceMetadata.set(key,meta);
        setReferences(draft,[key]);
        refreshReferences();
      } catch {if(draft===state.draft)showToast(()=>t('generation.referencesExpired'));}
    });
    function canSelectReference() {
      if (guestQuickDraft()) {
        state.pendingIntent = { type: 'transfer', withReference: false };
        route('login', { skipAuth: true });
        return false;
      }
      const hint = referenceHint();
      if (hint === 'generation.addReference') return true;
      showToast(() => t(hint));
      return false;
    }
    document.getElementById('referenceUploadButton').addEventListener('click', () => {
      if (canSelectReference()) document.getElementById('referenceFileInput').click();
    });
    document.getElementById('referenceFileInput').addEventListener('change', event => {
      const files = Array.from(event.target.files || []);
      event.target.value = '';
      if (files.length && canSelectReference()) upload.upload(files);
    });
    const dropZone=document.getElementById('generateComposer');
    dropZone.addEventListener('dragover',event=>{
      if (!event.dataTransfer?.types.includes('Files')) return;
      event.preventDefault();
      dropZone.classList.add('reference-drop');
    });
    dropZone.addEventListener('dragleave',event=>{
      if (!dropZone.contains(event.relatedTarget)) dropZone.classList.remove('reference-drop');
    });
    dropZone.addEventListener('drop',event=>{
      dropZone.classList.remove('reference-drop');
      if (!event.dataTransfer?.types.includes('Files')) return;
      event.preventDefault();
      if (canSelectReference()) upload.upload(Array.from(event.dataTransfer.files));
    });
    document.getElementById('newSession').addEventListener('click', () => {
      changeDraftContext();
      persistCurrentSession();
      state.draft = newGenerationDraft();
      applyDraft();
      renderNewConversationState();
    });
    document.getElementById('generationSearch').addEventListener('click', () => {
      document.getElementById('generationSearchControl').classList.add('expanded');
      document.getElementById('generationSearchInput').focus();
    });
    document.getElementById('generationSearchInput').addEventListener('input', event => {
      state.generationFilters.query = event.target.value.trim();
      applyGenerationFilters();
    });
    document.getElementById('generationSearchInput').addEventListener('keydown', event => {
      if (event.isComposing) return;
      if (event.key === 'Escape') {
        collapseGenerationSearch();
        document.getElementById('generationSearch').focus();
      }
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
    listenDocument('click', event => {
      if (!event.target.closest('.generation-filter, .generation-filter-menu')) closeGenerationMenu();
      if (!event.target.closest('#generationSearchControl')) collapseGenerationSearch();

      if (!searchWrap.contains(event.target) && !searchPanel.classList.contains('hidden')) closeSearchPanel();
    });
    function updateGenerationFilterLabels() {
      const baseLabels = { time: t("common.time"), mode: t("generation.mode"), operation: t("generation.status") };
      document.querySelectorAll('.generation-filter').forEach(button => {
        const key = generationFilterKeys[button.dataset.filterName];
        const value = state.generationFilters[key];
        const option = generationFilterOptions[key].find(item => item.value === value);
        button.querySelector('.filter-label').textContent = value === 'all' ? baseLabels[key] : generationOptionLabel(option);
      });
    }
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
    let announcementsChecked = false;
    function checkAnnouncements() {
      if (announcementsChecked) return;
      announcementsChecked = true;
      loadAnnouncements().then(result => {
        if (result?.unread && !lifecycle.signal.aborted && state.page !== 'login' && state.page !== 'home') {
          showToast(() => t('announcements.new'));
        }
      });
    }
    const profileBackdrop = document.getElementById('profileBackdrop');
    const profileClose = document.getElementById('profileClose');
    let profileTrigger = null, profileRenderVersion = 0;
    const profileEmail = mountProfileEmail({
      state,slider,signal:lifecycle.signal,onUnauthorized:expireAccount,
      onLinked: result => {
        if (checkSharedAccount()) return;
        sessionRevision++;
        state.authToken = result.token;
        try { localStorage.setItem(authStorageKey,result.token); } catch { /* Keep the current tab signed in. */ }
        // The old token is revoked. Recreate clients that capture it on entry.
        rewards.open(accountOptions);
        void refreshBalance();
        showToast(()=>t('profile.emailLinked'));
        profileClose.focus();
        if (state.page === 'recharge') void paymentUi.refreshMethods();
      }
    });
    const closeProfile = (restoreFocus = true) => {
      if (restoreFocus && profileEmail.saving()) return;
      profileEmail.reset();
      profileRenderVersion += 1; profileBackdrop.classList.add('hidden'); document.body.classList.remove('profile-dialog-open');
      document.getElementById('profilePasswordForm').reset(); document.getElementById('profilePasswordMessage').textContent = '';
      if (restoreFocus) (profileTrigger?.getClientRects().length ? profileTrigger :
        [...document.querySelectorAll('[data-profile-trigger]')].find(button => button.getClientRects().length))?.focus();
    };
    const renderProfile = async ({ preserveIdentity = false } = {}) => {
      const version = ++profileRenderVersion, token = state.authToken;
      const loading = document.getElementById('profileLoading'); const details = document.getElementById('profileDetails');
      loading.classList.remove('hidden'); bindText(loading, () => t("profile.loading")); details.classList.add('hidden');
      try {
        const response = await fetch('/api/user/auth/profile', { cache: 'no-store', headers: { Authorization: `Bearer ${token}` } });
        if (token !== state.authToken) return false;
        if (response.status === 401) return expireAccount();
        if (!response.ok) throw new UiError('errors.profileLoad');
        const profile = await response.json(); if (token !== state.authToken || version !== profileRenderVersion) return false;
        profileEmail.show(profile.email);
        const accountStatus = ['active', 'banned', 'disabled'].includes(profile.status)
          ? 'account.' + profile.status : 'account.statusUnknown';
        bindText(document.getElementById('profileStatus'), () => t(accountStatus));
        bindText(document.getElementById('profileCreatedAt'), () => profile.createdAt ? new Date(profile.createdAt).toLocaleDateString(getLocale()) : '—');
        if (!preserveIdentity) {
          document.getElementById('profileNickname').value = profile.nickname || '';
          document.getElementById('profileBiography').value = profile.biography || '';
          document.getElementById('profileIdentityMessage').textContent = '';
        }
        personalHome.setProfile(profile, { refreshAvatar: preserveIdentity });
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
      profileTrigger = trigger;
      profileBackdrop.classList.remove('hidden'); document.body.classList.add('profile-dialog-open'); profileClose.focus();
      const loaded = await renderProfile();
      if (loaded && !profileBackdrop.classList.contains('hidden')) {
        if (section === 'email' && !document.getElementById('emailLinkPanel').classList.contains('hidden'))
          return profileEmail.open();
        const target = document.getElementById(section === 'avatar' ? 'profileAvatarChoose' : section === 'password' ? 'profileCurrentPassword' : 'profileNickname');
        target.focus(); target.scrollIntoView({ block: 'nearest' });
      }
    };
    personalHome = mountPersonalHome({
      clips,
      state, request: (url, options) => window.fetch(url, { signal: lifecycle.signal, ...options }),
      signal: lifecycle.signal, showToast, refreshBalance,
      onEditProfile: openProfile, onUnauthorized: expireAccount,
      onSelectTag: tag => selectInspirationTag(tag, true),
      onOpenAuthor: authorId => { void openAuthorPage(authorId); },
      onOpenTask: async item => {
        const token = state.authToken;
        route('generate');
        if (workspace.compact && !canSwitchConversation()) return;
        const context = draftContextVersion;
        await ensureHistory(item.taskId);
        if (state.page !== 'generate' || token !== state.authToken || context !== draftContextVersion) return;
        const task = serverTasks.get(item.taskId);
        if (!task?.sessionId || !sessionTimelines.has(task.sessionId)) { showToast(() => t("errors.taskUnavailable")); return; }
        if (workspace.compact) {
          if (!canSwitchConversation()) return;
          selectConversation(task.sessionId);
        } else loadSession(task.sessionId);
        document.querySelector(`#timeline [data-task-id="${item.taskId}"]`)?.scrollIntoView({ block: 'center' });
      }
    });
    publicAuthor = mountPublicAuthor({ clips, request: fetch, signal: lifecycle.signal,
      onBack: () => route('inspiration', { skipAuth: true }),
      getAuthToken: key => key === 'userId' ? state.userId : state.authToken,
      onRequireLogin: () => {
        if (state.loggedIn) expireAccount();
        state.pendingIntent = { type: 'route', page: 'author' };
        route('login');
      }, showToast,
      onOpenWork: (index, collection, authorId) => openDetail(index, collection, authorId)
    });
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
        if (response.status === 401) return expireAccount();
        if (!response.ok) throw apiError(result, 'errors.profileSave');
        personalHome.setProfile(result); updateQuota();
        document.getElementById('profileNickname').value = result.nickname; document.getElementById('profileBiography').value = result.biography;
        bindText(message, () => t("profile.saved")); message.dataset.success = 'true';
      } catch (failure) { if (token === state.authToken) bindText(message, () => errorText(failure, 'errors.profileSave')); }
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
        if (response.status === 401) return expireAccount();
        if (!response.ok) throw new UiError("errors.avatarUpload");
        showToast(() => t("profile.avatarUpdated")); await renderProfile({ preserveIdentity: true });
      } catch (error) { if (token === state.authToken) showToast(() => errorText(error, 'errors.avatarUpload')); }
      finally { button.disabled = false; button.innerHTML = `<i data-lucide="image-plus" aria-hidden="true"></i>${h("profile.changeAvatar")}`; if (window.lucide) lucide.createIcons(); event.target.value = ''; }
    });
    document.getElementById('profileAvatarReset').addEventListener('click', async () => {
      const button = document.getElementById('profileAvatarReset'), token = state.authToken; button.disabled = true;
      try {
        const response = await fetch('/api/user/auth/profile/avatar', { method: 'DELETE', headers: { Authorization: `Bearer ${token}` } });
        if (token !== state.authToken) return;
        if (response.status === 401) return expireAccount();
        if (!response.ok) throw new UiError("errors.avatarReset");
        await renderProfile({ preserveIdentity: true }); showToast(() => t("profile.avatarReset"));
      } catch { if (token === state.authToken) showToast(() => t("errors.avatarResetRetry")); }
      finally { button.disabled = false; }
    });
    document.getElementById('profilePasswordForm').addEventListener('submit', async event => {
      event.preventDefault(); const message = document.getElementById('profilePasswordMessage'); const submit = document.getElementById('profilePasswordSubmit');
      const currentPassword = document.getElementById('profileCurrentPassword').value; const newPassword = document.getElementById('profileNewPassword').value; const confirmation = document.getElementById('profileConfirmPassword').value;
      if (!currentPassword) { bindText(message, () => t("errors.currentPasswordRequired")); return; }
      if (newPassword.length < 8 || newPassword.length > 72) { bindText(message, () => t("errors.passwordLength")); return; }
      if (newPassword !== confirmation) { bindText(message, () => t("errors.passwordMismatch")); return; }
      const token = state.authToken; submit.disabled = true; bindText(message, () => t("common.updating"));
      try {
        const response = await fetch('/api/user/auth/profile/password', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` }, body: JSON.stringify({ currentPassword, newPassword }) });
        if (token !== state.authToken) return;
        if (response.status === 401) return expireAccount();
        if (!response.ok) { const error = await response.json().catch(() => null); throw apiError(error, "errors.passwordUpdate"); }
        bindText(message, () => t("auth.passwordUpdated")); setTimeout(() => { if (token === state.authToken) document.getElementById('accountAction').click(); }, 900);
      } catch (error) { if (token === state.authToken) bindText(message, () => errorText(error, 'errors.passwordUpdateRetry')); }
      finally { submit.disabled = false; }
    });
    document.getElementById('watermarkSwitch').addEventListener('change', event => showToast(() => event.target.checked ? t("account.watermarkEnabled") : t("account.watermarkDisabled")));
    document.getElementById('accountAction').addEventListener('click', () => {
      if (!state.loggedIn) return;
      const token = state.authToken;
      forgetAccount();
      route('inspiration');
      showToast(() => t('auth.signedOut'));
      void fetch('/api/user/auth/logout', {
        method: 'POST', headers: { Authorization: 'Bearer ' + token }, keepalive: true
      }).catch(() => { /* The local session has already been cleared. */ });
    });
    let loginAttempt = 0;
    function focusAuthControl(node) {
      node.focus();
    }
    const wechat = mountWechatLogin({
      signal:lifecycle.signal,
      focus:focusAuthControl,
      context:()=>{
        const invitationCode = invitationInput.value.trim();
        if (state.authMode === 'register' && !validInvitation(invitationCode)) return null;
        return {
          page:state.pendingIntent?.type === 'route' ? state.pendingIntent.page : null,
          artwork:detailLoginHash(state.authMode,state.pendingIntent),
          mode:state.authMode, invitationCode
        };
      },
      restore:saved=>{
        const intent = detailLogin(saved.artwork);
        state.pendingIntent = intent || (saved.page ? {type:'route',page:saved.page} : null);
        if (intent) history.replaceState(history.state,'','#'+saved.artwork);
        resetInvitation(saved.invitationCode);
        setAuthMode(intent?.mode || saved.mode || 'login');
      },
      onSession:result=>acceptWechatSession(result,false),
      onBinding:()=>{
        setAuthMode('register');
        focusAuthControl(document.getElementById('registerModeButton'));
      },
      onCancel:()=>{
        selectAuthMode('login',true);
        focusAuthControl(document.getElementById('usernameInput'));
      }
    });
    document.getElementById('loginClose').addEventListener('click', () => {
      const intent = state.pendingIntent;
      state.pendingIntent = null;
      if (intent?.type === 'artwork') {
        history.replaceState(history.state, '', '#detail/' + intent.id);
        return loadSharedWork(intent.id, intent.action);
      }
      const back = state.previousPage;
      if (back === 'home') return route('home');
      if (back === 'detail' && detailArtworks[state.selected]) return loadSharedWork(detailArtworks[state.selected].id);
      route(back === 'author' && currentAuthorId ? back : 'inspiration');
    });
    const loginModeButton = document.getElementById('loginModeButton');
    const registerModeButton = document.getElementById('registerModeButton');
    const registrationFields = document.querySelectorAll('#loginForm .register-only');
    const sendVerificationButton = document.getElementById('sendVerificationButton');
    const agreement = document.getElementById('agreement');
    const invitationInput = document.getElementById('invitationInput');
    const invitationClear = document.getElementById('invitationClear');
    function resetInvitation(value = '') {
      invitationInput.value = value;
      invitationInput.setAttribute('aria-invalid', 'false');
      invitationClear.classList.toggle('hidden', !value);
    }
    function editInvitation() {
      if (invitationInput.getAttribute('aria-invalid') === 'true') {
        bindText(document.getElementById('loginError'), () => '');
      }
      resetInvitation(invitationInput.value);
      if (invitationFromHash(location.hash)) history.replaceState(history.state, '', '#login');
    }
    function validInvitation(value) {
      if (!value || /^[A-Za-z0-9]{12}$/.test(value)) return true;
      const error = document.getElementById('loginError');
      error.classList.toggle('notice',false);
      invitationInput.setAttribute('aria-invalid','true');
      bindText(error, () => t('errors.invalidInvitation'));
      invitationInput.focus();
      return false;
    }
    invitationInput.addEventListener('input', editInvitation);
    invitationClear.addEventListener('click', () => {
      invitationInput.value = '';
      editInvitation();
      invitationInput.focus();
    });
    let invalidLinkField;
    function clearLinkError() {
      if (!invalidLinkField) return;
      invalidLinkField.setAttribute('aria-invalid','false');
      invalidLinkField.removeAttribute('aria-describedby');
      invalidLinkField = null;
      bindText(document.getElementById('loginError'), () => '');
    }
    function showLinkFieldError(id,key) {
      clearLinkError();
      const error = document.getElementById('loginError');
      error.classList.toggle('notice',false);
      bindText(error, () => t(key));
      if (!wechat.binding()) return;
      invalidLinkField = document.getElementById(id);
      invalidLinkField.setAttribute('aria-invalid','true');
      invalidLinkField.setAttribute('aria-describedby','loginError');
      invalidLinkField.focus();
    }
    for (const id of ['passwordInput','verificationCodeInput','agreement']) {
      const field = document.getElementById(id);
      field.addEventListener(id === 'agreement' ? 'change' : 'input', () => {
        if (field === invalidLinkField) clearLinkError();
      });
    }
    let mailAttempt = 0;
    // A different email can request a code without inheriting the previous cooldown.
    const recentCodes = new Map();
    let countdownTimer;
    function updateCodeButton() {
      clearTimeout(countdownTimer);
      const now = Date.now();
      const email = document.getElementById('usernameInput').value.trim().toLowerCase();
      const sentUntil = recentCodes.get(email);
      const seconds = Math.ceil(((sentUntil || 0) - now) / 1000);
      sendVerificationButton.disabled = seconds > 0;
      if (seconds > 0) {
        sendVerificationButton.textContent = seconds + 's';
        countdownTimer = setTimeout(updateCodeButton, 1000);
      } else {
        bindText(sendVerificationButton, () => t(sentUntil ? 'auth.resendCode' : 'auth.sendCode'));
      }
    }
    function authRequest(url, body, signal) {
      return window.fetch(url, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body), signal
      });
    }
    function cancelAuthRequests() {
      clearLinkError();
      loginAttempt += 1;
      mailAttempt += 1;
      slider.cancel();
      wechat.setEmailBusy(false);
      if (state.authMode === 'register') invitationInput.disabled = invitationClear.disabled = false;
      updateCodeButton();
      document.getElementById('loginSubmit').disabled = false;
    }
    let registrationIdentity = '';
    document.getElementById('usernameInput').addEventListener('input', () => {
      if (state.authMode === 'register') {
        const next = document.getElementById('usernameInput').value.trim().toLowerCase();
        if (registrationIdentity && registrationIdentity !== next) reader.reset();
        registrationIdentity = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(next) ? next : '';
      }
      cancelAuthRequests();
      document.getElementById('verificationCodeInput').value = '';
      bindText(document.getElementById('loginError'), () => '');
    });
    function setAuthMode(mode) {
      registrationIdentity = '';
      reader.reset();
      cancelAuthRequests();
      wechat.clearNotices();
      state.authMode = mode;
      if (state.page === 'login') showEntrance(mode, state.previousPage === 'home');
      const registering = mode === 'register';
      const linking = !!wechat.binding();
      const existing = linking && !registering;
      const creatingWithWechat = linking && registering;
      if (linking && registerModeButton.previousElementSibling === loginModeButton) registerModeButton.after(loginModeButton);
      if (!linking && loginModeButton.previousElementSibling === registerModeButton) loginModeButton.after(registerModeButton);
      bindText(loginModeButton, () => t(linking ? 'auth.wechatExisting' : 'auth.signIn'));
      bindText(registerModeButton, () => t(linking ? 'auth.wechatNew' : 'auth.registerTab'));
      loginModeButton.classList.toggle('active', !registering);
      registerModeButton.classList.toggle('active', registering);
      loginModeButton.setAttribute('aria-selected', String(!registering));
      registerModeButton.setAttribute('aria-selected', String(registering));
      registrationFields.forEach(field => field.classList.toggle('hidden', !registering));
      document.getElementById('wechatAccountHint').classList.toggle('hidden', !creatingWithWechat);
      for (const id of ['usernameLabel','usernameInput','passwordLabel','passwordInput']) {
        const control = document.getElementById(id);
        control.classList.toggle('hidden',creatingWithWechat);
        if (id.endsWith('Input')) control.disabled = creatingWithWechat;
      }
      document.getElementById('passwordHelp').classList.toggle('hidden',!registering || linking);
      document.getElementById('verificationCodeRow').classList.toggle('hidden',!registering || linking);
      document.getElementById('verificationCodeInput').disabled = !registering || linking;
      agreement.disabled = !registering;
      invitationInput.disabled = invitationClear.disabled = !registering;
      invitationInput.setAttribute('aria-invalid', 'false');
      agreement.checked = false;
      bindText(document.getElementById('loginTitle'), () => linking ? t('auth.wechatSetup') : registering ? t("auth.registerTitle") : t("auth.loginTitle"));
      const returningToArt = state.pendingIntent?.type === 'artwork';
      bindText(document.getElementById('loginSubtitle'), () =>
        returningToArt ? t('share.authReturn') : linking ? t('auth.wechatLinkHint') : registering ? t("auth.registerCopy") : t("auth.loginCopy"));
      bindText(document.getElementById('usernameLabel'), () => existing ? t("auth.originalEmail") : registering ? t("auth.email") : t("auth.emailOrAccount"));
      bindText(document.getElementById('passwordLabel'), () => existing ? t('auth.currentPassword') : registering ? t("auth.setPassword") : t("auth.password"));
      bindText(document.getElementById('loginSubmit'), () => existing ? t('auth.wechatBind') : linking ? t('auth.wechatRegister') : registering ? t("auth.register") : t("auth.signIn"));
      document.getElementById('usernameInput').value = '';
      document.getElementById('passwordInput').value = '';
      document.getElementById('verificationCodeInput').value = '';
      document.getElementById('passwordInput').autocomplete = registering ? 'new-password' : 'current-password';
      updateCodeButton();
      bindText(document.getElementById('loginError'), () => '');
    }
    function selectAuthMode(mode, reset = false) {
      if (!reset && mode === state.authMode) return;
      setAuthMode(mode);
      const nextHash = detailLoginHash(mode, state.pendingIntent);
      if (nextHash) history.replaceState(history.state, '', '#' + nextHash);
      else if (!wechat.binding()) history.replaceState(history.state, '', '#' + mode);
    }
    loginModeButton.addEventListener('click', () => selectAuthMode('login'));
    registerModeButton.addEventListener('click', () => selectAuthMode('register'));
    document.getElementById('authModeSwitch').addEventListener('keydown', event => {
      if (!['ArrowLeft','ArrowRight','Home','End'].includes(event.key)) return;
      event.preventDefault();
      const login = event.key === 'End' ? !!wechat.binding() : event.key === 'Home' ? !wechat.binding() : state.authMode === 'register';
      selectAuthMode(login ? 'login' : 'register');
      (login ? loginModeButton : registerModeButton).focus();
    });
    sendVerificationButton.addEventListener('click', async () => {
      if (!wechat.canUseEmail() || sendVerificationButton.disabled) return;
      if (state.authMode !== 'register' || wechat.binding()) return;
      const email = document.getElementById('usernameInput').value.trim();
      const error = document.getElementById('loginError');
      error.classList.toggle('notice', false);
      if (!email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return showLinkFieldError('usernameInput','errors.emailInvalid');
      clearLinkError();
      sendVerificationButton.disabled = true;
      wechat.setEmailBusy(true);
      const attempt = ++mailAttempt;
      bindText(error, () => '');
      try {
        const response = await slider.run('verification_code', email, (proof, signal) =>
          authRequest('/api/user/auth/verification-codes', { email, ...proof }, signal));
        if (attempt !== mailAttempt || lifecycle.signal.aborted) return;
        if (!response) { sendVerificationButton.disabled = false; sendVerificationButton.focus(); return; }
        const result = response.status === 204 ? {} : await response.json();
        if (attempt !== mailAttempt || lifecycle.signal.aborted) return;
        if (!response.ok) throw apiError(result, "errors.verificationSend");
        document.getElementById('verificationCodeInput').focus();
        error.classList.toggle('notice', true);
        bindText(error, () => t("auth.codeSent"));
        for (const [key, until] of recentCodes) if (until <= Date.now()) recentCodes.delete(key);
        recentCodes.set(email.toLowerCase(), Date.now() + 60000);
        updateCodeButton();
      } catch (failure) {
        if (attempt !== mailAttempt || lifecycle.signal.aborted) return;
        sendVerificationButton.disabled = false;
        sendVerificationButton.focus();
        bindText(error, () => errorText(failure, 'errors.verificationSend'));
      } finally {
        if (attempt === mailAttempt) wechat.setEmailBusy(false);
      }
    });
    document.getElementById('loginForm').addEventListener('submit', async event => {
      event.preventDefault();
      if (!wechat.canUseEmail()) return;
      const wechatAttempt = wechat.binding();
      const error = document.getElementById('loginError');
      error.classList.toggle('notice', false);
      const username = document.getElementById('usernameInput').value.trim();
      const password = document.getElementById('passwordInput').value;
      const registering = state.authMode === 'register';
      const verificationCode = document.getElementById('verificationCodeInput').value.trim();
      const invitationCode = registering ? invitationInput.value.trim().toUpperCase() : '';
      clearLinkError();
      const creatingWithWechat = wechatAttempt && registering;
      const needsProof = registering || !!wechatAttempt;
      if (!creatingWithWechat) {
        if (!username) return showLinkFieldError('usernameInput',needsProof ? 'errors.emailRequired' : 'errors.accountRequired');
        if (needsProof && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(username)) return showLinkFieldError('usernameInput','errors.emailInvalid');
        if (registering && !/^\d{6}$/.test(verificationCode)) return showLinkFieldError('verificationCodeInput','errors.verificationRequired');
        if (!password) return showLinkFieldError('passwordInput','errors.passwordRequired');
        if (registering && (password.length < 8 || password.length > 72)) return showLinkFieldError('passwordInput','errors.passwordLength');
        if (wechatAttempt && new TextEncoder().encode(password).length > 72)
          return showLinkFieldError('passwordInput','errors.wechatPasswordBytes');
      }
      if (registering && (!agreement.checked || !reader.ready())) return showLinkFieldError('agreement','errors.agreementRequired');
      if (!validInvitation(invitationCode)) return;
      error.classList.toggle('notice', needsProof);
      bindText(error, () => registering ? t("auth.creatingAccount") : wechatAttempt ? t('auth.wechatBinding') : '');
      const submit = document.getElementById('loginSubmit');
      if (submit.disabled) return;
      submit.disabled = true;
      wechat.setEmailBusy(true,!!creatingWithWechat);
      if (registering) invitationInput.disabled = invitationClear.disabled = true;
      const attempt = ++loginAttempt;
      let loginResult;
      try {
        const registration = registering ? {
          ...(!wechatAttempt ? { email: username, password, verificationCode } : {}), agreementAccepted: agreement.checked, agreementVersions: reader.versions,
          ...(invitationCode ? { invitationCode } : {})
        } : null;
        if (wechatAttempt) {
          loginResult = registering ? await wechat.register(registration)
            : await wechat.bind({email:username,password},slider);
          if (attempt !== loginAttempt || lifecycle.signal.aborted) return;
          if (!loginResult) {
            wechat.setEmailBusy(false);
            bindText(error, () => '');
            submit.disabled = false;
            submit.focus();
            return;
          }
        } else {
          const response = registering
            ? await authRequest('/api/user/auth/register',registration,lifecycle.signal)
            : await slider.run('login', username, (proof, signal) =>
                authRequest('/api/user/auth/login', { username, password, ...proof }, signal));
          if (attempt !== loginAttempt || lifecycle.signal.aborted) return;
          if (!response) { submit.disabled = false; submit.focus(); return; }
          loginResult = await response.json();
          if (!response.ok) {
            const fallback = registering ? (response.status >= 500 ? 'errors.registerUnavailable' : 'errors.registerFailed')
              : response.status === 401 ? 'errors.invalidCredentials' : 'errors.loginUnavailable';
            throw apiError(loginResult, fallback, {status: response.status});
          }
        }
        if (attempt !== loginAttempt || lifecycle.signal.aborted) return;
      } catch (loginFailure) {
        if (attempt !== loginAttempt || lifecycle.signal.aborted) return;
        // Re-enable the fieldset before focusing a field that needs correction.
        if (wechatAttempt) wechat.setEmailBusy(false);
        if (registering) invitationInput.disabled = invitationClear.disabled = false;
        submit.disabled = false;
        if (wechatAttempt && ['errors.wechatExpired','errors.wechatUnavailable','errors.wechatConflict',
            'errors.wechatInactive','errors.wechatUncertain'].includes(loginFailure.messageKey)) {
          wechat.exitBinding(loginFailure);
          return;
        }
        error.classList.toggle('notice', false);
        if (wechatAttempt && loginFailure.messageKey === 'errors.invalidCredentials')
          return showLinkFieldError('passwordInput',loginFailure.messageKey);
        if (registering && loginFailure.messageKey === 'errors.agreementChanged') reader.reset();
        if (registering && loginFailure.messageKey === 'errors.invalidInvitation') {
          invitationInput.setAttribute('aria-invalid', 'true');
          invitationInput.focus();
        } else submit.focus();
        bindText(error, () => errorText(loginFailure, registering ? 'errors.registerUnavailable' : 'errors.loginUnavailable'));
        return;
      } finally {
        if (attempt === loginAttempt) wechat.setEmailBusy(false);
      }
      if (wechatAttempt) return acceptWechatSession(loginResult,registering);
      finishSignIn(loginResult,registering);
    });
    function acceptWechatSession(result,registering) {
      wechat.completeBinding();
      // A sign-in in a different tab may have finished while the API response was in flight.
      if (checkSharedAccount()) {
        void window.fetch('/api/user/auth/logout', {
          method:'POST', headers:{ Authorization:'Bearer ' + result.token }, keepalive:true, redirect:'error'
        }).catch(()=>{});
        return;
      }
      finishSignIn(result,registering);
    }
    function finishSignIn(loginResult,registering) {
      const error = document.getElementById('loginError');
      clearGenerationHistory();
      state.authToken = loginResult.token;
      try { localStorage.setItem(authStorageKey, state.authToken); } catch { /* Memory-only session. */ }
      state.userId = loginResult.userId;
      sessionsStorageKey = `dream-space-generation-sessions:${loginResult.userId}`;
      state.loggedIn = true;
      state.creditsRemaining = loginResult.creditsRemaining;
      state.creditsTotal = loginResult.creditsTotal;
      error.textContent = '';
      syncAccountState();
      const intent = state.pendingIntent;
      state.pendingIntent = null;
      if (intent?.type === 'artwork') {
        history.replaceState(history.state, '', '#detail/' + intent.id);
        loadSharedWork(intent.id, intent.action);
      }
      else if (intent?.type === 'transfer') {
        route('generate', { skipAuth: true, editDraft: true });
        if (intent.withReference && intent.referenceUrl) void importPublicReference(intent.referenceUrl);
        if (intent.usedDefaults) showToast(() => t('generation.useDefaults'));
        else if (!intent.withReference) showToast(() => t("auth.draftRestored"));
      }
      else if (intent?.type === 'route') {
        if (intent.page === 'author') void openAuthorPage(currentAuthorId);
        else if (intent.page === 'detail') loadSharedWork(detailArtworks[state.selected].id);
        else route(intent.page, { freshSession: true });
      }
      else if (intent?.type === 'download') {
        loadSharedWork(detailArtworks[state.selected].id, 'download');
      }
      else { route('profile', { freshSession: true }); showToast(() => registering ? t("auth.registered") : t("auth.signedIn")); }
    }
    document.getElementById('timeline').addEventListener('click', event => {
      const starter = event.target.closest('.starter-prompt');
      if (starter) {
        const item = starterPrompts[Number(starter.dataset.starterIndex)];
        const prompt = t(item.key);
        state.draft.prompt = prompt;
        applyDraft();
        workspace.open();
        return;
      }
      const downloadButton = event.target.closest('.result-download');
      if (downloadButton) {
        downloadGeneratedImage(downloadButton.dataset.source);
        return;
      }
      const previewButton = event.target.closest('.result-preview');
      if (previewButton) {
        openImagePreview(previewButton.dataset.source, previewButton.querySelector('img')?.alt || t('brand.name'), previewButton);
        return;
      }
      if (!event.target.closest('.rerun') && !event.target.closest('.task-actions .action-btn:first-child')) return;
      const task = event.target.closest('.task');
      const prompt = task?.querySelector('.task-prompt')?.textContent?.split(/通用模型|写实模型|动漫模型/)[0]?.trim() || '';
      state.draft.prompt = prompt;
      applyDraft();
      workspace.open();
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
        if (nextName !== originalName) row.dataset.title = nextName;
        if (row.dataset.sessionId === state.currentSessionId && row.isConnected) conversations.setTitle(row.dataset.title);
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
        if ([...unconfirmedSubmissions.values()].some(pending => pending.body.sessionId === row.dataset.sessionId)) {
          return showToast(() => t('generation.checkBeforeDelete'));
        }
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
          if (failed) throw new UiError(failed.status === 401 ? 'errors.deleteSessionExpired' : 'errors.deleteSessionFailed');
        } catch (error) {
          showToast(() => error.messageKey ? errorText(error) : t("errors.deleteConnection"));
          deleteButton.disabled = false;
          return;
        }
        taskIds.forEach(id => { clearTimeout(taskPolls.get(id)); taskPolls.delete(id); });
        sessionTimelines.delete(deletedSessionId);
        phoneDrafts.delete(deletedSessionId);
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
    // Only discard the exact edit the user agreed to remove. The user may
    // have switched conversations or kept typing while the delete was in flight.
    function discardDeletedEdit(task, draft, original) {
      if (!draft || Object.keys(draft).some(key => draft[key] !== original[key])) return;
      if (phoneDrafts.get(task.sessionId) === draft) phoneDrafts.delete(task.sessionId);
      if (previousDraft === draft) previousDraft = newGenerationDraft();
      if (state.draft === draft && !upload.pending && !referenceImportRequest) {
        changeDraftContext();
        state.draft = newGenerationDraft();
        applyDraft();
      }
    }

    function removeSubmissionCard(article) {
      const timeline = document.getElementById('timeline');
      const visible = [...timeline.querySelectorAll('.task:not([hidden])')];
      const index = visible.indexOf(article);
      const neighbor = visible[index + 1] || visible[index - 1];
      article.remove();
      const row = document.querySelector('.session-row.active');
      // Never discard a server session or overwrite a separate parked phone draft.
      if (!timeline.querySelector('.task') && row?.dataset.localOnly === 'true' && !phoneDrafts.has(null)) {
        sessionTimelines.delete(state.currentSessionId);
        row.remove();
        renderNewConversationState({ keepEditor: true });
        clearQuote();
        scheduleQuote();
        renderParameterOptions();
        persistSessions();
      } else {
        addDateHeadings(timeline);
        persistCurrentSession();
      }
      applyGenerationFilters();
      const folded = workspace.compact && document.getElementById('composerOpen').getAttribute('aria-expanded') !== 'true';
      const focus = neighbor?.querySelector('.task-actions button:enabled') || document.getElementById(folded ? 'composerOpen' : 'generatePrompt');
      focus.focus({ preventScroll: true });
    }

    document.getElementById('timeline').addEventListener('click', async event => {
      const button = event.target.closest('[data-task-action], [data-submission-action]');
      if (!button || button.disabled) return;
      const article = button.closest('[data-task-id]');
      if (button.dataset.submissionAction) {
        if (button.dataset.submissionAction === 'check' && article?.dataset.submission === 'uncertain') {
          const pending = unconfirmedSubmissions.get(article.dataset.taskId);
          if (pending) await sendSubmission(pending);
          return;
        }
        if (article?.dataset.submission !== 'declined' || !article.dataset.taskId.startsWith('pending-')) return;
        if (button.dataset.submissionAction === 'copy') {
          const key = await submissionCard.copyPrompt(article.querySelector('.task-prompt-text'));
          if (article.isConnected) showToast(() => t(key));
        } else if (button.dataset.submissionAction === 'remove') {
          removeSubmissionCard(article);
        }
        return;
      }
      const task = serverTasks.get(article.dataset.taskId);
      if (!task) return;
      if (phoneTaskChanges.has(task.id)) return showToast(() => t('generation.updatingTask'));
      if (button.dataset.taskAction === 'check') {
        if (task.status !== 'reconciliation_required' || taskRequests.has(task.id)) return;
        button.setAttribute('aria-busy','true');
        try { await pollGenerationTask(task.id, task.sessionId); }
        finally { button.removeAttribute('aria-busy'); }
        return;
      }
      if (['edit', 'retry'].includes(button.dataset.taskAction)) {
        if (workspace.compact && !canSwitchConversation()) return;
        changeDraftContext();
        const next=draftFromTask(task);
        const other=isVideo(next)===video()?pairedDrafts.get(state.draft):state.draft;
        if(other){pairedDrafts.set(next,other);pairedDrafts.set(other,next);}
        state.draft=next;
        applyDraft();
        workspace.open();
        return;
      }
      if (button.dataset.taskAction === 'privacy') {
        const makePrivate = !task.privateContent;
        if (!confirm(makePrivate
          ? t("generation.confirmPrivate")
          : t("generation.confirmUnprivate"))) return;
        button.disabled = true;
        const token = state.authToken;
        if (workspace.compact) phoneTaskChanges.add(task.id);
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
          if (current) {
            updateTaskStatus(result, current);
            if (current.isConnected) window.lucide?.createIcons();
          }
          sessionTimelines.set(task.sessionId,host.innerHTML); persistSessions();
          const parked = phoneDrafts.get(task.sessionId);
          if (makePrivate && parked?.sourceTaskId === task.id) parked.privateContent = true;
          if (state.draft.sourceTaskId === task.id && makePrivate) { state.draft.privateContent = true; applyDraft(); }
          if (state.currentSessionId === task.sessionId) current?.querySelector('[data-task-action="privacy"]')?.focus();
          showToast(() => makePrivate ? t("generation.madePrivate") : t("generation.removedPrivacy"));
        } catch(error) {
          if (token === state.authToken) showToast(() => errorText(error, 'errors.privacyUpdate'));
          button.disabled = false;
        } finally {
          if (token === state.authToken) phoneTaskChanges.delete(task.id);
        }
        return;
      }
      if (button.dataset.taskAction !== 'delete') return;
      const edit = workspace.compact && state.draft.sourceTaskId === task.id ? state.draft : null;
      if (edit && !canSwitchConversation()) return;
      if (!confirm(t(edit ? 'generation.deleteEditedTask' : 'common.confirmDelete'))) return;
      const original = edit && { ...edit };
      button.disabled = true;
      const token = state.authToken;
      if (workspace.compact) phoneTaskChanges.add(task.id);
      try {
        const response = await fetch(`/api/user/generation/tasks/${task.id}`, { method:'DELETE', headers:{Authorization:`Bearer ${token}`} });
        if (!response.ok && response.status !== 404) throw new UiError("errors.taskDelete");
        if (token !== state.authToken) return;
        taskRequests.delete(task.id); clearTimeout(taskPolls.get(task.id)); taskPolls.delete(task.id); serverTasks.delete(task.id);
        discardDeletedEdit(task, edit, original);
        const host = state.currentSessionId === task.sessionId ? document.getElementById('timeline') : document.createElement('div');
        if (state.currentSessionId !== task.sessionId) host.innerHTML = sessionTimelines.get(task.sessionId) || '';
        host.querySelector(`[data-task-id="${task.id}"]`)?.remove();
        addDateHeadings(host);
        sessionTimelines.set(task.sessionId,host.innerHTML); persistSessions();
        if (workspace.compact && state.currentSessionId === task.sessionId) applyGenerationFilters();
      } catch (error) {
        if (token === state.authToken) showToast(() => errorText(error, 'errors.delete'));
        button.disabled = false;
      } finally {
        if (token === state.authToken) phoneTaskChanges.delete(task.id);
      }
    });
    listenDocument('keydown', event => {
      if (document.querySelector('dialog[open]')) return;
      if (event.key === 'Escape' && !document.getElementById('imagePreviewBackdrop').classList.contains('hidden')) { closeImagePreview(); return; }
      if (event.key === 'Escape' && !announcementBackdrop.classList.contains('hidden')) { closeAnnouncements(); return; }
      if (event.key === 'Escape' && !profileBackdrop.classList.contains('hidden')) { closeProfile(); return; }
      const accountDialog = [announcementBackdrop, profileBackdrop].find(dialog => !dialog.classList.contains('hidden'));
      if (event.key === 'Tab' && accountDialog) {
        const focusable = [...accountDialog.querySelectorAll('button:not(:disabled), input:not(:disabled), textarea:not(:disabled)')].filter(node => !node.closest('.hidden'));
        if (focusable.length) {
          const first = focusable[0]; const last = focusable[focusable.length - 1];
          if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
          else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
        }
      }
      if (state.page !== 'detail' || event.defaultPrevented || document.querySelector('dialog[open]')
          || event.target.closest?.('dialog, #generateComposer, .parameter-menu')) return;
      if (event.key === 'Escape') closePublicDetail();
      if (event.target?.tagName==='VIDEO')return;
      if (event.key === 'ArrowUp' && state.selected > 0) openDetail(state.selected - 1);
      if (event.key === 'ArrowDown' && state.selected < detailArtworks.length - 1) openDetail(state.selected + 1);
    });

    renderSearchHistory();
    applyDraft();
    renderNewConversationState();
    syncAccountState();
    // A quick click on Create during startup should join the pending identity
    // check. Resolving it updates the header, never the chosen public route.
    function restoreIdentity() {
      if (sessionIdentityReady) return sessionIdentityReady;
      if (!state.loggedIn) setEntranceAccount('checking');
      const token = state.authToken;
      const pending = validateStoredSession().finally(() => {
        if (sessionIdentityReady !== pending) return;
        sessionIdentityReady = null;
        if (!lifecycle.signal.aborted && token && token === state.authToken && !state.loggedIn) {
          setEntranceAccount('retry');
        }
      });
      sessionIdentityReady = pending;
      return pending;
    }
    document.getElementById('identityRetry').addEventListener('click', () => void restoreIdentity());
    // Protected deep links wait for a verified session. A network error keeps
    // the stored session but never reveals a cached private page.
    let resumePage = '', recoveryId = 0;
    async function recoverSession(page) {
      const id = ++recoveryId;
      resumePage = page;
      showEntrance(null);
      Object.values(pages).forEach(element => element.classList.add('hidden'));
      const waiting = document.getElementById('sessionPage');
      waiting.classList.remove('hidden');
      const retry = document.getElementById('sessionRetry');
      retry.disabled = true;
      bindText(document.getElementById('sessionStatus'), () => t('common.loading'));
      const valid = await restoreIdentity();
      if (id !== recoveryId || resumePage !== page || waiting.classList.contains('hidden')) return;
      retry.disabled = false;
      if (!valid && state.authToken) {
        bindText(document.getElementById('sessionStatus'), () => t('account.sessionRetry'));
        return;
      }
      if (id === recoveryId && !waiting.classList.contains('hidden')) {
        const invitation = invitationFromHash(location.hash);
        if (invitation) return openInvitation(invitation);
        const intent = detailLogin(location.hash);
        if (intent && valid) {
          state.pendingIntent = null;
          history.replaceState(history.state, '', '#detail/' + intent.id);
          return loadSharedWork(intent.id, intent.action);
        }
        if (intent) {
          resetInvitation();
          state.pendingIntent = intent;
          setAuthMode(intent.mode);
        }
        route(page, { freshSession: valid });
      }
    }
    document.getElementById('sessionRetry').addEventListener('click', () => recoverSession(resumePage));
    function captureReturn() {
      const orderId = paymentReturnOrder(location.hash, location.search);
      if (!orderId) return;
      paymentReturn = paypalReturnContext(location.hash, location.search) || { orderId };
      const url = new URL(location.href);
      for (const key of ['order_id', 'token', 'PayerID', 'paypal_return', 'paypal_cancel']) url.searchParams.delete(key);
      url.hash = 'recharge';
      history.replaceState(history.state, '', url);
    }
    function openInvitation(code) {
      state.pendingIntent = null;
      if (state.loggedIn) {
        history.replaceState(history.state, '', '#profile');
        return route('profile');
      }
      setAuthMode('register');
      resetInvitation(code);
      route('login');
    }
    function readRoute(initial = false) {
      let hash = location.hash.slice(1);
      const outcome = wechatOutcome(location.hash);
      if (outcome) {
        history.replaceState(history.state, '', '#login');
        // An account already active in this browser wins over a late provider return.
        if (state.authToken || state.loggedIn) {
          const artwork = wechat.discard();
          const intent = detailLogin(artwork);
          if (intent) {
            history.replaceState(history.state,'','#'+artwork);
            if (!state.loggedIn) return recoverSession('login');
            history.replaceState(history.state,'','#detail/'+intent.id);
            return loadSharedWork(intent.id,intent.action);
          }
          return state.loggedIn ? route('profile') : recoverSession('login');
        }
        if (state.page === 'login') return void wechat.enter(outcome);
        return route('login',{wechatOutcome:outcome});
      }
      const target = accountRoute(hash);
      if (target === 'recharge' || (initial && !hash)) {
        captureReturn();
        if (paymentReturn) hash = 'recharge';
      }
      const invitation = invitationFromHash(hash);
      if (invitation) {
        if (!state.loggedIn && state.authToken) return recoverSession('login');
        return openInvitation(invitation);
      }
      const workId = detailId(hash);
      const intent = detailLogin(hash);
      if (workId) {
        if (initial && state.authToken) void restoreIdentity();
        if (state.page !== 'detail' || sharedId !== workId) loadSharedWork(workId);
        return;
      }
      if (intent) {
        if (state.loggedIn) {
          history.replaceState(history.state, '', '#detail/' + intent.id);
          loadSharedWork(intent.id, intent.action);
        } else if (state.authToken) {
          void recoverSession('login');
        } else if (state.page !== 'login' || detailLoginHash(state.authMode,state.pendingIntent) !== hash) {
          resetInvitation();
          state.pendingIntent = intent;
          setAuthMode(intent.mode);
          route('login');
        }
        return;
      }
      if (state.page === 'login' && state.pendingIntent?.type === 'artwork') {
        state.pendingIntent = null;
        setAuthMode('login');
      }
      const authorId = authorRouteId(hash);
      const page = accountRoute(hash) || (['home', 'generate', 'login', 'register', 'detail', 'inspiration'].includes(hash)
        ? hash : !hash ? 'home' : 'inspiration');
      if (initial && state.authToken) {
        if (!authorId && (protectedRoutes.has(page) || page === 'login' || page === 'register')) return recoverSession(page);
        void restoreIdentity();
      }
      if (authorId) {
        if (state.page !== 'author' || authorId !== currentAuthorId) void openAuthorPage(authorId);
        return;
      }
      if (page === 'detail') {
        const work = detailArtworks[state.selected];
        if (!work) return route('inspiration');
        return loadSharedWork(work.id);
      }
      if ((page === 'login' || page === 'register') && state.page === 'login' && !wechat.binding()
          && pages.session.classList.contains('hidden')) {
        if (state.authMode !== page) setAuthMode(page);
        return;
      }
      if (initial || page !== state.page || (page === 'recharge' && paymentReturn) || !pages.session.classList.contains('hidden')) {
        route(page, { keepRoot: !hash });
      }
    }
    readRoute(true);
    window.addEventListener('hashchange', () => readRoute(), { signal: lifecycle.signal });
    // Never carry private UI across a login/logout in a second tab.
    const checkSharedAccount = () => {
      let stored;
      try { stored = localStorage.getItem(authStorageKey) || ''; } catch { return; }
      if (stored !== state.authToken) {
        forgetAccount();
        location.reload();
        return true;
      }
      return false;
    };
    window.addEventListener('storage', event => {
      if (event.key === authStorageKey || event.key === null) checkSharedAccount();
    }, { signal: lifecycle.signal });
    window.addEventListener('pageshow', event => {
      if (event.persisted) {
        checkSharedAccount();
        if (state.loggedIn && accountSection(state.page)) { rewards.refresh(); void refreshBalance(); }
        if (state.page === 'detail' && sharedId && !previousDraft) loadSharedWork(sharedId);
      }
    }, { signal: lifecycle.signal });
    onLocaleChange(() => {
      personalHome.syncNavigation(); updateQuota(); updateGenerationFilterLabels(); updatePromptLengthHint(); refreshReferences();
      renderMasonry(); renderSearchHistory(); addDateHeadings(document.getElementById('timeline'));
      for(const node of document.querySelectorAll('#timeline [data-task-id]')) { const task=serverTasks.get(node.dataset.taskId); if(task)updateTaskStatus(task,node); }
      if(window.lucide)lucide.createIcons();
    }, lifecycle.signal);
    if (window.lucide) lucide.createIcons({ attrs: { width: 18, height: 18, 'stroke-width': 1.8 } });

  return () => {
    leaveSharedWork();
    slider.cancel();
    lifecycle.abort();
    switchingModel?.abort();
    clearQuote();
    upload.reset();
    for (const key of referencePreviewUrls.keys()) disposePreview(key);
    paymentUi.stopPolling();
    assetUrls.forEach(url => URL.revokeObjectURL(url));
    timers.forEach(id => window.clearTimeout(id));
    timers.clear();
  };
}
