package com.dreamspace.shared.security;

import java.net.InetAddress;

/** Reject private, reserved and synthetic DNS destinations. */
public final class PublicAddress {
  private PublicAddress() {}

  public static boolean allowed(InetAddress ip) {
    byte[] a=ip.getAddress();
    int x=a[0]&255,y=a[1]&255,z=a[2]&255;
    if (a.length==4) {
      return x!=0 && x!=10 && x!=127 && !(x==100 && y>=64 && y<128)
          && !(x==169 && y==254) && !(x==172 && y>=16 && y<32)
          && !(x==192 && (y==168 || y==0 && (z==0 || z==2) || y==88 && z==99))
          && !(x==198 && (y==18 || y==19 || y==51 && z==100)) && !(x==203 && y==0 && z==113) && x<224;
    }
    // Globally routed unicast only. Exclude special-purpose and tunneling blocks.
    return (x&224)==32 && !(x==32 && y==1 && (z<=1 || z==13 && (a[3]&255)==184))
        && !(x==32 && y==2) && !(x==63 && y==255 && z<16);
  }
}
