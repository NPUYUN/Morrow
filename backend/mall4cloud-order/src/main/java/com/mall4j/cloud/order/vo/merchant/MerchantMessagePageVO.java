package com.mall4j.cloud.order.vo.merchant;

import java.util.List;

public record MerchantMessagePageVO(List<MerchantMessageVO> list, long total, int pages,
                                    int pageNum, int pageSize) { }
