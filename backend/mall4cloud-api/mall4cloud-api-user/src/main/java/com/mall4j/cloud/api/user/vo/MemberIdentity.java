package com.mall4j.cloud.api.user.vo;

public record MemberIdentity(String userId,String memberLevelId,String memberLevel,boolean active,int version) { }
