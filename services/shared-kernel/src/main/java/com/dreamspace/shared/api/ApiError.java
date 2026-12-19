package com.dreamspace.shared.api;
import java.util.Map;
public record ApiError(String code,String message,String requestId,String messageKey,Map<String,Object> params) {
  public ApiError(String code,String message,String requestId){this(code,message,requestId,null,Map.of());}
  public ApiError { params=params==null?Map.of():Map.copyOf(params); }
}
