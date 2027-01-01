package com.dreamspace.admin.models;

import com.dreamspace.admin.models.AiTagModelAdminController.AiTagModelConfigRequest;
import com.dreamspace.admin.models.ModelAdminController.ConfigurationRequest;
import com.dreamspace.shared.images.ModelDraft.Config;
import com.dreamspace.shared.images.ModelDraft.Pricing;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Portable values only. No user data, database encryption material or historical operations. */
record TransferData(List<Template> templates, List<Model> models, List<Legacy> legacy,
                    List<AiTagModelConfigRequest> tags, Tariff tariff) {
  record Template(String code,int version,String media,boolean current,boolean archived,
                  PresetRules.Parameters parameters) {}
  record Model(UUID id,String stage,String code,int presetVersion,boolean enabled,boolean preferred,
               boolean approved,Config config,Pricing pricing,String primary,String backup,
               boolean primaryRevoked,boolean backupRevoked) {
    @Override public String toString(){return "Model["+stage+"]";}
  }
  record Legacy(String stage,boolean preferred,ConfigurationRequest config,boolean primaryRevoked,boolean backupRevoked) {
    @Override public String toString(){return "Legacy["+stage+"]";}
  }
  record Tariff(Integer standard2k,Integer standard4k,Integer promo2k,Integer promo4k,
                OffsetDateTime startsAt,OffsetDateTime endsAt) {}
  @Override public String toString(){return "Model transfer";}
}
