package com.mall4j.cloud.platform.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * @author lhd
 * @date 2020/12/22
 */
public class ChangeAccountDTO {
    private Integer version;
    public Integer getVersion() { return version; }
    public void setVersion(Integer value) { version = value; }

    @NotNull(message = "userId not null")
    @Schema(description = "用户id" )
    @com.fasterxml.jackson.annotation.JsonAlias("sysUserId")
    private Long userId;

    @NotBlank(message = "username not blank")
    @Schema(description = "用户名" )
    @com.fasterxml.jackson.annotation.JsonAlias("userName")
    private String username;

    @Schema(description = "密码" )
    private String password;

    @NotNull(message = "status not null")
    @Schema(description = "状态 1启用 0禁用" )
    private Integer status;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    @Override
    public String toString() {
        return "ChangeAccountDTO{" +
                "userId=" + userId +
                ", username='" + username + '\'' +
                ", password='[REDACTED]'" +
                ", status=" + status +
                '}';
    }
}
