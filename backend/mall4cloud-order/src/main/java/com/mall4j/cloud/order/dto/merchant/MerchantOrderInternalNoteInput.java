package com.mall4j.cloud.order.dto.merchant;

import jakarta.validation.constraints.NotNull;

public class MerchantOrderInternalNoteInput {
    @NotNull
    private Integer version;
    @NotNull
    private String note;

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
}
