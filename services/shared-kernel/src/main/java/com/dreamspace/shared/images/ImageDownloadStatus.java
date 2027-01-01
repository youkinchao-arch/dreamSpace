package com.dreamspace.shared.images;

/** A closed list of safe explanations. Never surface raw exception text or result links. */
public final class ImageDownloadStatus {
  private ImageDownloadStatus() {}

  public static final int AUTO_LIMIT = 3;
  public static final int MANUAL_LIMIT = 2;

  public static String reason(String code) {
    if (code == null) return "首次取图未完成";
    if (code.matches("http_[1-5][0-9]{2}"))
      return "图片服务器返回 HTTP " + code.substring(5) + switch (code) {
        case "http_401", "http_403", "http_404", "http_410" -> "，链接可能已失效";
        case "http_429" -> "，请求过于频繁";
        default -> "";
      };
    return switch (code) {
      case "dns" -> "无法解析图片服务器域名";
      case "dns_virtual" -> "域名解析为虚拟地址，未能核实公网地址";
      case "unsafe_host" -> "图片地址未通过公网 HTTPS 安全校验";
      case "tls" -> "图片服务器的 HTTPS 连接校验失败";
      case "timeout" -> "下载图片超时";
      case "size" -> "图片为空或超出大小限制";
      case "format" -> "图片内容、格式或尺寸不符合模型要求";
      case "receipt" -> "未能验证原取图回执";
      case "storage" -> "未能确认图片已完整保存";
      case "interrupted" -> "取图中断";
      default -> "图片服务器连接失败";
    };
  }
}
