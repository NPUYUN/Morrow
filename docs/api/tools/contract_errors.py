"""Business error codes have fixed status and retry semantics."""
ERRORS={}
def e(code,status,message,retry=False,state='REJECTED'):
    ERRORS[code]={'httpStatus':status,'message':message,'retryable':retry,'operationState':state}
for c,msg in [('A00004','未登录或会话无效'),('A00008','登录已过期'),('A00009','刷新令牌失效')]:e(c,401,msg)
e('FORBIDDEN',403,'无权执行此操作')
e('NOT_FOUND',404,'内容不存在或不可访问')
e('VALIDATION_FAILED',422,'请求字段不符合契约')
e('A00002',422,'请求字段校验失败')
e('A00003',400,'请求JSON或参数无法读取')
e('A00001',422,'请求未通过业务校验')
e('A00005',500,'服务结果暂未确认，请查询后重试同一请求',True,'UNKNOWN')
e('SERVICE_UNAVAILABLE',503,'服务暂不可用，写入结果须查询',True,'UNKNOWN')
e('RATE_LIMITED',429,'操作过于频繁，请稍后重试',True)
groups={
401:{'PASSWORD_INCORRECT':'账号或密码错误','PAYMENT_PASSWORD_INVALID':'余额支付密码错误','SMS_CODE_INVALID':'验证码错误','SMS_CODE_EXPIRED':'验证码已过期','WECHAT_CODE_INVALID':'微信登录code无效','SIGNATURE_INVALID':'签名无效'},
403:{'ACCOUNT_DISABLED':'账号已停用','CAPTCHA_REQUIRED':'请先完成图形验证','PHONE_BIND_REQUIRED':'请先验证并绑定手机号','CONFIG_KEY_FORBIDDEN':'此配置键不可读取或修改'},
404:{'ACCOUNT_NOT_FOUND':'账号不存在'},
423:{'ACCOUNT_LOCKED':'连续错密已锁定15分钟'},
429:{'SMS_RATE_LIMITED':'短信发送频率超限'},
413:{'FILE_TOO_LARGE':'文件超过用途允许大小'},
415:{'FILE_TYPE_INVALID':'文件类型不受支持'},
422:{'CAPTCHA_INVALID':'图形校验失败','QUANTITY_INVALID':'数量或增量不合法','REGION_INVALID':'地区ID或名称不一致','TRACKING_INVALID':'承运商或运单号不合法','REFUND_EXCEEDS_PAID':'累计退款超过可退实付','REFUND_QUANTITY_EXCEEDED':'累计退货数量超过可退数量','FILE_HASH_MISMATCH':'文件摘要不一致','SKU_COMBINATION_DUPLICATED':'SKU组合或商家编码重复','STOCK_BELOW_RESERVED':'调整后在库不能少于预占'},
409:{
'VERSION_CONFLICT':'数据版本已变化，请刷新','IDEMPOTENCY_CONFLICT':'同一幂等键不能对应不同请求','RESOURCE_CONFLICT':'记录名称或唯一键已存在','RESOURCE_IN_USE':'记录正在被引用不能删除','PHONE_ALREADY_REGISTERED':'手机号已注册','OUT_OF_STOCK':'可售库存不足','PRODUCT_UNAVAILABLE':'商品当前不可售','CATEGORY_DISABLED':'分类已停用','SHOP_CLOSED':'店铺禁止新交易','PRODUCT_REVIEW_REQUIRED':'商品须审核通过后上架','ADDRESS_REQUIRED':'缺少有效收货地址','ADDRESS_LIMIT':'最多保存10个收货地址','DEFAULT_ADDRESS_REQUIRED':'请先设置其他默认地址再删除','QUOTE_EXPIRED':'报价已超过5分钟，请重新确认','PRICE_CHANGED':'提交时价格变化，请重新报价','COUPON_UNAVAILABLE':'所选券不适用或不可用','COUPON_SOLD_OUT':'优惠券已领完','COUPON_CLAIM_LIMIT':'已达到每人领取上限','POINTS_INSUFFICIENT':'可用积分不足','BALANCE_INSUFFICIENT':'可用余额不足','PURCHASE_LIMIT':'超过活动限购额度','ACTIVITY_NOT_ACTIVE':'活动未开始、已结束或停用','SCHEDULE_CONFLICT':'排期或同SKU活动配置冲突','ORDER_STATE_CONFLICT':'订单状态不允许本操作','ORDER_ALREADY_PAID':'订单已支付，请走已付取消/售后流程','ADDRESS_CHANGE_REQUIRES_REQUOTE':'地址变化须关闭旧支付组并重新报价','PAYMENT_CHANNEL_UNAVAILABLE':'支付渠道不可用','AFTERSALE_INELIGIBLE':'当前订单明细不满足售后资格','AFTERSALE_STATE_CONFLICT':'售后状态已变化','REVIEW_NOT_ALLOWED':'该订单明细当前不可评价/编辑','REVIEW_ALREADY_EXISTS':'该明细已提交主评价','APPEND_REVIEW_EXPIRED':'已超过主评后30天','REVIEW_ALREADY_APPENDED':'该主评已追加过一次','FILE_NOT_READY':'文件尚未校验完成或不可访问','APPLICATION_STATE_CONFLICT':'入驻申请状态不允许本操作','SHOP_NAME_EXISTS':'店铺名称已占用','LAST_ADMIN_PROTECTED':'不能删除或停用最后一个有效管理员','PICKUP_UNAVAILABLE':'所选取件时段不可用','CALLBACK_AMOUNT_MISMATCH':'渠道回报金额/币种与业务快照不一致'},
}
for status,items in groups.items():
    for code,msg in items.items():e(code,status,msg,code in ['SMS_RATE_LIMITED','FILE_NOT_READY'])
e('PAYMENT_IN_PROGRESS',409,'支付或退款结果尚未确认，须查询原尝试',True,'PROCESSING')
