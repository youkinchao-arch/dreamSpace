package com.dreamspace.admin.settings;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.io.IOException;

/** Billing configuration must reject decimals and strings instead of silently truncating them. */
public class PricingIntegerDeserializer extends JsonDeserializer<Integer> {
  @Override public Integer deserialize(JsonParser parser,DeserializationContext context) throws IOException {
    if(parser.currentToken()!=JsonToken.VALUE_NUMBER_INT) return (Integer)context.handleUnexpectedToken(Integer.class,parser);
    return parser.getIntValue();
  }
  public static class Revision extends JsonDeserializer<Long> {
    @Override public Long deserialize(JsonParser parser,DeserializationContext context) throws IOException {
      if(parser.currentToken()!=JsonToken.VALUE_NUMBER_INT) return (Long)context.handleUnexpectedToken(Long.class,parser);
      return parser.getLongValue();
    }
  }
}
