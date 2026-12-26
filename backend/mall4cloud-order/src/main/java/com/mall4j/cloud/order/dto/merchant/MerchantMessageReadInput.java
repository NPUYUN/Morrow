package com.mall4j.cloud.order.dto.merchant;

import java.util.List;

public class MerchantMessageReadInput {
    private String scope;
    private List<String> ids = List.of();
    private Boolean all;

    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public List<String> getIds() { return ids; }
    public void setIds(List<String> ids) { this.ids = ids; }
    public Boolean getAll() { return all; }
    public void setAll(Boolean all) { this.all = all; }
}
