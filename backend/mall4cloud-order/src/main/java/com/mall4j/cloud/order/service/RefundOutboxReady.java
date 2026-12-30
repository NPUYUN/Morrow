package com.mall4j.cloud.order.service;

/** A wake-up hint only. The worker must still claim a committed PENDING row. */
public record RefundOutboxReady() { }
