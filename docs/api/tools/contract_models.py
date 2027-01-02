"""Request and response schemas; generated artifacts are the integration baseline."""
from copy import deepcopy
S={}
def ref(n): return {'$ref':'#/components/schemas/'+n}
def st(d,e='示例',lo=1,hi=100,**kw): return dict(type='string',description=d,minLength=lo,maxLength=hi,examples=[e],**kw)
def num(d,e=1,lo=0,hi=9007199254740991,**kw): return dict(type='integer',description=d,minimum=lo,maximum=hi,examples=[e],**kw)
def flag(d,e=True): return dict(type='boolean',description=d,examples=[e])
def en(d,vs): return dict(type='string',description=d,enum=vs,examples=[vs[0]])
def arr(i,d,lo=0,hi=100): return dict(type='array',description=d,items=i,minItems=lo,maxItems=hi)
def obj(n,p,req=None,d=''):
    S[n]=dict(type='object',description=d or n,properties=p,required=list(p) if req is None else req,additionalProperties=False)
    return ref(n)
def extend(n,base,p,req=None,omit=(),d=''):
    props=deepcopy(S[base]['properties']);props.update(p)
    for k in omit:props.pop(k,None)
    return obj(n,props,req,d)
def nullable(s): return {'anyOf':[deepcopy(s),{'type':'null'}]}
ID=st('Leaf ID，十进制字符串，1—9223372036854775807；服务端再校验Long边界','1001',hi=19,pattern=r'^[1-9][0-9]{0,18}$')
REFUND_ID=st('原退款业务号；不透明字符串，保留前缀与原值','refund-1001',hi=128,pattern=r'^[A-Za-z0-9_-]+$')
ROOT=st('父ID；顶级字符串0，其余不超过Long.MAX_VALUE','0',hi=19,pattern=r'^(0|[1-9][0-9]{0,18})$')
KEY=st('服务端不透明业务标识','Q_demo_1001',hi=80,pattern=r'^[A-Za-z0-9_-]+$')
TIME=st('UTC ISO8601，带Z或明确偏移','2026-11-29T02:00:00Z',hi=35,format='date-time')
DATE=st('公历日期YYYY-MM-DD','2026-11-29',hi=10,format='date')
FEE=num('人民币整数分，非元/浮点',29900,hi=1000000000000)
MEASURE_DECIMAL=r'^(?=[0-9.]*[1-9])(?:0|[1-9][0-9]{0,11})(?:\.[0-9]{1,3})?$'
COUNT=num('非负整数数量',10,hi=2147483647)
NAME=st('名称或标题','数码生活')
TEXT=st('纯文本，展示转义','商品资料完整。',lo=0,hi=500)
URL=st('HTTPS可访问URL；本机可loopback HTTP','https://example.com/product.jpg',hi=2048,format='uri')
PHONE=st('11位大陆手机号','13800000000',lo=11,hi=11,pattern=r'^1[3-9][0-9]{9}$')
STATUS=num('1启用，0停用',1,hi=1)
VER=num('乐观锁版本；更新/动作回传',1,lo=1,hi=2147483647)
SECRET=st('只写；禁止响应/日志/审计存储明文','Example_123',lo=4,hi=20,writeOnly=True)
PWD=st('消费者6—20位，大写/小写/数字/特殊符号至少两类，不等于手机号','Example#123',lo=6,hi=20,writeOnly=True)
ACCOUNT=st('员工账号4—16位字母数字下划线，不能纯数字','morrow_staff',lo=4,hi=16,pattern=r'^(?![0-9]+$)[A-Za-z0-9_]{4,16}$')
PAY=en('支付状态',['PENDING','PROCESSING','SUCCEEDED','FAILED','UNKNOWN','CLOSED'])
CHANNEL=en('支付渠道',['ALIPAY','WECHAT','PAYPAL','BALANCE'])
SALE=en('服务端综合可售状态',['ON_SALE','OFF_SHELF','SHOP_CLOSED','REVIEWING','REJECTED','CATEGORY_DISABLED','DELETED'])
AFTER=en('售后状态',['PENDING_REVIEW','WAIT_RETURN','RETURNING','WAIT_INSPECTION','REFUNDING','COMPLETED','REJECTED','PLATFORM_PENDING','CLOSED'])
ORDER=num('1待付款2待发货3待收货5完成6关闭',1,enum=[1,2,3,5,6])
obj('FieldError',{'field':st('JSON字段路径','items[0].quantity'),'code':st('字段错误','MINIMUM'),'message':NAME})
obj('ErrorDetails',{'fieldErrors':arr(ref('FieldError'),'字段错误'),'relatedIds':arr(ID,'关联业务ID'),'retryable':flag('可查询/重试同一意图'),'retryAfterSeconds':num('建议等待秒数',60,hi=86400),'operationState':en('写入确定性',['REJECTED','PROCESSING','UNKNOWN']),'recoveryId':nullable(KEY)},['fieldErrors','relatedIds','retryable','operationState'])
obj('ApiError',{'code':st('业务错误码','OUT_OF_STOCK'),'msg':st('中文错误','库存不足，请调整数量。',hi=200),'data':{'type':'null'},'requestId':KEY,'details':ref('ErrorDetails')})
obj('VersionInput',{'version':VER})
obj('ReasonInput',{'version':VER,'reason':st('原因必填','资料需补充',hi=500)})
obj('StatusInput',{'version':VER,'status':STATUS,'reason':TEXT})
obj('ReviewDecision',{'version':VER,'decision':en('审核结果',['APPROVE','REJECT']),'reason':TEXT},d='REJECT时reason不得为空；APPROVE可空。')
obj('Created',{'id':ID,'version':VER})
obj('CaptchaRequest',{'captchaType':en('滑动验证类型',['blockPuzzle']),'clientNonce':KEY})
obj('CaptchaChallenge',{'captchaToken':KEY,'backgroundUrl':URL,'pieceUrl':URL,'expiresAt':TIME})
obj('CaptchaCheck',{'captchaToken':KEY,'encryptedPoint':st('按验证码challenge协议加密的轨迹','opaque-encrypted-point',hi=4096)})
obj('CaptchaProof',{'captchaVerification':st('一次性图形验证凭证','opaque-captcha-proof',hi=4096),'expiresAt':TIME})
obj('LoginInput',{'principal':st('消费者手机号，员工账号','13800000000',hi=32),'credentials':SECRET,'sysType':num('0消费者1商家2平台',0,enum=[0,1,2]),'captchaVerification':st('触发图形校验时必填','opaque-captcha-proof',hi=4096)},['principal','credentials','sysType'])
obj('TokenInfo',{'accessToken':st('Authorization原始令牌，不加Bearer','example-access-token-not-valid',hi=4096),'expiresIn':num('访问Token秒数',1800,hi=1800),'refreshToken':st('刷新Token，轮换旧值失效','example-refresh-token-not-valid',hi=4096),'refreshExpiresIn':num('刷新Token秒数',604800,hi=604800),'sysType':num('身份',0,enum=[0,1,2])})
obj('RefreshInput',{'refreshToken':st('刷新令牌','example-refresh-token-not-valid',hi=4096)})
obj('SmsInput',{'phone':PHONE,'scene':en('验证码不得跨场景复用',['REGISTER','LOGIN','RESET_PASSWORD','CHANGE_PHONE','PAYMENT_PASSWORD']),'captchaVerification':st('图形凭证','opaque-captcha-proof',hi=4096)})
obj('SmsResult',{'requestId':KEY,'cooldownSeconds':num('冷却秒数',60,lo=60,hi=60),'expiresIn':num('有效10分钟',600,lo=600,hi=600)})
CODE=st('短信验证码；只写','123456',lo=6,hi=6,pattern=r'^\d{6}$',writeOnly=True)
obj('SmsLoginInput',{'phone':PHONE,'smsRequestId':KEY,'code':CODE})
obj('RegisterInput',{'userName':PHONE,'password':PWD,'smsRequestId':KEY,'smsCode':CODE,'nickName':st('昵称','林同学',hi=20),'agreementVersion':st('同意协议版本','2026-11',hi=32)},['userName','password','smsRequestId','smsCode','agreementVersion'])
obj('ResetPasswordInput',{'phone':PHONE,'smsRequestId':KEY,'code':CODE,'newPassword':PWD})
obj('ChangePasswordInput',{'oldPassword':SECRET,'newPassword':SECRET},d='按Token身份验证：消费者6—20两类；商家4—16字母数字下划线且非纯数字；平台6—16。修改后所有该身份会话失效。')
obj('WechatLoginInput',{'code':st('wx.login一次性code，不是AppSecret','example-wx-code',hi=256),'phoneProof':st('绑定手机号需要的服务端凭证','opaque-phone-proof',hi=4096)},['code'])
obj('SecurityInfo',{'maskedPhone':st('脱敏手机号','138****0000',hi=20),'paymentPasswordSet':flag('已设置余额支付密码'),'sessions':num('有效会话数',1,hi=100)})
obj('PaymentPasswordInput',{'smsRequestId':KEY,'smsCode':CODE,'newPassword':PWD},d='技术默认：余额密码采用消费者6—20位/两类策略；与登录密码独立存储。')
obj('FileCreate',{'scene':en('用途',['AVATAR','PRODUCT','REVIEW','AFTERSALE','AFTERSALE_INSPECTION','SHOP_QUALIFICATION','SHOP_BANNER']),'contextId':st('AFTERSALE_INSPECTION时必填，等于商家退货售后ID；其他用途省略','9001',hi=19,pattern=r'^[1-9][0-9]{0,18}$'),'fileName':st('文件名','product.jpg',hi=200),'contentType':en('允许MIME',['image/jpeg','image/png','image/webp','video/mp4','application/pdf']),'size':num('字节；图片10MiB，售后视频50MiB，资质PDF10MiB',102400,lo=1,hi=52428800),'sha256':st('小写内容摘要','0'*64,lo=64,hi=64,pattern=r'^[0-9a-f]{64}$')},['scene','fileName','contentType','size','sha256'],d='AFTERSALE_INSPECTION仅商家身份，contextId必须等于当前店铺RETURNING状态的售后ID；沿用售后图像/MP4大小与MIME策略。既有AFTERSALE消费者上传不变。')
obj('UploadHeaders',{'Content-Type':st('上传MIME','image/jpeg',hi=100)})
obj('UploadTicket',{'fileId':ID,'uploadUrl':URL,'method':en('方法',['PUT']),'headers':ref('UploadHeaders'),'expiresAt':TIME,'maxSize':num('最大字节',10485760,lo=1,hi=52428800)})
obj('FileComplete',{'sha256':st('内容摘要','0'*64,lo=64,hi=64,pattern=r'^[0-9a-f]{64}$')})
obj('FileInfo',{'fileId':ID,'url':URL,'thumbnailUrl':URL,'contentType':st('已验证MIME','image/jpeg'),'size':num('字节',102400,lo=1,hi=52428800),'status':en('仅READY可关联业务',['UPLOADING','PROCESSING','READY','REJECTED']),'expiresAt':nullable(TIME)},['fileId','url','contentType','size','status'])
obj('Category',{'categoryId':ID,'parentId':ROOT,'name':st('分类名','耳机音响',hi=255),'level':num('平台0/1/2；店铺最多0/1',0,hi=2),'imgUrl':nullable(URL),'status':STATUS,'seq':num('排序',1,hi=999999),'version':VER,'categories':arr(ref('Category'),'子分类，叶子空数组',hi=500)},['categoryId','parentId','name','level','status','seq','version','categories'])
obj('HotSearch',{'hotSearchId':ID,'title':st('热搜标题','课程热搜',hi=100),'content':st('热搜词/内容','无线耳机',hi=30),'seq':num('排序',1,hi=999999),'status':STATUS,'shopId':ROOT,'version':VER})
obj('Banner',{'imgId':ID,'title':NAME,'imgUrl':URL,'targetType':en('点击目标',['PRODUCT','SHOP','ACTIVITY']),'targetId':ID,'spuId':nullable(ID),'shopId':ROOT,'seq':num('排序',1,hi=999999),'status':STATUS,'startsAt':TIME,'endsAt':TIME,'version':VER},['imgId','title','imgUrl','targetType','targetId','shopId','seq','status','startsAt','endsAt','version'])
obj('AttributeValue',{'name':NAME,'value':st('属性展示','黑色',hi=255)})
obj('Sku',{'skuId':ID,'skuName':NAME,'properties':st('兼容规格文本','颜色:黑色;款式:标准款',hi=500),'priceFee':FEE,'marketPriceFee':FEE,'stock':COUNT,'reservedStock':COUNT,'actualStock':COUNT,'imgUrl':URL,'version':VER})
obj('ProductCard',{'spuId':ID,'spuName':NAME,'shopId':ID,'shopName':NAME,'priceFee':FEE,'marketPriceFee':FEE,'mainImgUrl':URL,'hasStock':flag('有可售库存'),'saleNum':COUNT,'saleStatus':SALE,'categoryId':ID})
obj('SearchGroup',{'spus':arr(ref('ProductCard'),'保留当前PC分组响应结构')})
obj('ReviewSummary',{'count':COUNT,'averageRating':dict(type='number',description='一位小数',minimum=0,maximum=5,examples=[4.8])})
obj('ReturnPolicy',{'supportsSevenDay':flag('支持七天无理由'),'exclusions':arr(NAME,'排除条件',hi=20)})
extend('ProductDetail','ProductCard',{'name':NAME,'sellingPoint':st('卖点','适合通勤与日常聆听',lo=0,hi=80),'imgUrls':st('兼容逗号分隔图集','https://example.com/product.jpg',hi=20000),'images':arr(URL,'图集',lo=1,hi=9),'detail':st('经清洗富文本；当前PC纯文本降级','轻盈佩戴，适合日常使用。',lo=0,hi=100000),'totalStock':COUNT,'skus':arr(ref('Sku'),'SKU',lo=1,hi=500),'attributes':arr(ref('AttributeValue'),'商品参数'),'reviewSummary':ref('ReviewSummary'),'unavailableReason':nullable(TEXT),'returnPolicy':ref('ReturnPolicy')},omit=('spuName',))
obj('ShopPublic',{'shopId':ID,'shopName':NAME,'logoUrl':nullable(URL),'description':TEXT,'businessStatus':en('经营状态',['NOT_OPEN','OPEN','CLOSED']),'categories':arr(ref('Category'),'店铺分类'),'banners':arr(ref('Banner'),'轮播',hi=9),'notice':TEXT,'serviceContact':st('公开客服信息','在线客服',lo=0)})
obj('CartItem',{'cartItemId':ID,'spuId':ID,'skuId':ID,'spuName':NAME,'skuName':NAME,'imgUrl':URL,'count':num('累计数量',1,lo=1,hi=999),'isChecked':num('0未选1选中',1,hi=1),'skuPriceFee':FEE,'totalAmount':FEE,'available':flag('可交易'),'availableStock':COUNT,'unavailableReason':nullable(TEXT)})
obj('CartShop',{'shopId':ID,'shopName':NAME,'shopCartItem':arr(ref('CartItem'),'本店购物项')})
obj('Cart',{'shopCarts':arr(ref('CartShop'),'店铺组'),'totalMoney':FEE,'checkedCount':COUNT,'invalidCount':COUNT})
obj('CartChange',{'spuId':ID,'skuId':ID,'count':num('增量，非目标数量；非0；累计最终1—999',1,lo=-999,hi=999,**{'not':{'const':0}}),'shopCartItemId':ID},['spuId','skuId','count'])
obj('CartCheck',{'shopCartItemId':ID,'isChecked':num('0未选1选中',1,hi=1)})
obj('AddressWrite',{'consignee':st('收货人','林同学',lo=2,hi=20),'mobile':PHONE,'provinceId':ID,'cityId':ID,'areaId':ID,'province':st('省，服务端按ID核对','陕西省',hi=30),'city':st('市','西安市',hi=30),'area':st('区县','长安区',hi=30),'addr':st('详细地址','校园示例收件处',lo=5,hi=100),'isDefault':num('0普通1默认',1,hi=1),'postCode':st('邮编可空','710000',lo=0,hi=6)},['consignee','mobile','provinceId','cityId','areaId','province','city','area','addr','isDefault'])
extend('Address','AddressWrite',{'addrId':ID,'version':VER,'consignee':st('历史读模型保留原文；新写仍限制2至20字','林同学',lo=1,hi=500),'addr':st('历史地址原文；新写仍限制5至100字','校园示例收件处',lo=0,hi=500),'provinceId':nullable(ID),'cityId':nullable(ID),'areaId':nullable(ID),'unavailableReason':nullable(TEXT)})
extend('AddressUpdate','AddressWrite',{'addrId':ID,'version':VER})
S['Address']['allOf']=[{'if':{'anyOf':[{'required':[field],'properties':{field:{'type':'null'}}} for field in ['provinceId','cityId','areaId']]},'then':{'properties':{'unavailableReason':{'type':'string','minLength':1}}}}]
obj('Area',{'areaId':ID,'parentId':ROOT,'name':NAME,'level':num('省0市1区2',0,hi=2)})
obj('Profile',{'userId':ID,'nickname':st('昵称','林同学',hi=20),'phone':PHONE,'gender':en('性别',['UNDISCLOSED','MALE','FEMALE']),'birthday':nullable(DATE),'email':st('邮箱，可空','demo@example.com',lo=0,hi=254),'avatarUrl':nullable(URL),'memberLevel':st('会员等级','普通会员',hi=30),'version':VER})
obj('ProfileUpdate',{'nickname':st('昵称','林同学',hi=20),'gender':en('性别',['UNDISCLOSED','MALE','FEMALE']),'birthday':nullable(DATE),'email':st('邮箱可空','demo@example.com',lo=0,hi=254),'avatarFileId':nullable(ID),'version':VER})
obj('OrderCounts',{'pendingPayment':COUNT,'pendingShipment':COUNT,'pendingReceipt':COUNT,'pendingReview':COUNT,'aftersales':COUNT})
obj('PointsAccount',{'ledgerBalance':num('账面可负，退款撤销已用赠分时允许',1280,lo=-9007199254740991),'availablePoints':COUNT,'reservedPoints':COUNT,'expiringPoints':COUNT,'nextExpiryAt':nullable(TIME),'signedToday':flag('今日签到',False),'consecutiveDays':COUNT,'nextSignReward':num('下次奖励1—7',3,lo=1,hi=7),'exchangeRate':num('100分抵1元',100,lo=100,hi=100),'maxDeductionRate':dict(type='number',description='券后商品抵分上限',const=0.5,examples=[0.5])})
obj('AccountSummary',{'profile':ref('Profile'),'points':ref('PointsAccount'),'availableCouponCount':COUNT,'balanceFee':FEE,'orderCounts':ref('OrderCounts'),'unreadMessages':COUNT,'favoriteCount':COUNT})
S['PointsAccount']['properties']['version']=VER
S['PointsAccount']['required'].append('version')
obj('PointsEntry',{'entryId':ID,'type':en('流水类型；ADJUSTMENT表示有原因及审计的管理员纠错',['PURCHASE_REWARD','REVIEW_REWARD','SIGN_IN','DEDUCTION','REFUND_RETURN','REWARD_REVERSAL','EXPIRY','EXCHANGE','ADJUSTMENT']),'delta':num('有符号积分',3,lo=-9007199254740991),'balanceAfter':num('账面余额',1283,lo=-9007199254740991),'businessId':KEY,'batchExpiresAt':nullable(TIME),'createdAt':TIME,'remark':TEXT})
obj('SignResult',{'alreadySigned':flag('重复签到不奖励',False),'rewardPoints':num('奖励积分，重复为0',3,hi=7),'account':ref('PointsAccount')})
obj('Coupon',{'couponId':ID,'couponInstanceId':ID,'name':NAME,'scope':en('范围',['SHOP','PLATFORM']),'shopId':nullable(ID),'thresholdFee':FEE,'discountFee':FEE,'startsAt':TIME,'expiresAt':TIME,'remainingQuantity':COUNT,'perUserLimit':num('每人限领',1,lo=1,hi=100),'eligibleSpuIds':arr(ID,'空表示范围内所有商品',hi=1000),'claimedCount':COUNT,'status':en('模板状态',['DRAFT','SCHEDULED','ACTIVE','ENDED','DISABLED']),'instanceStatus':en('个人券状态',['AVAILABLE','RESERVED','USED','EXPIRED']),'unavailableReason':nullable(TEXT)},['couponId','name','scope','thresholdFee','discountFee','startsAt','expiresAt','remainingQuantity','perUserLimit','eligibleSpuIds','claimedCount','status'])
obj('ActivitySku',{'skuId':ID,'activityPriceFee':FEE,'activityStock':COUNT,'perUserLimit':num('每用户每SKU上限',2,lo=1,hi=999),'soldCount':COUNT,'reservedCount':COUNT})
obj('Activity',{'activityId':ID,'name':NAME,'shopId':nullable(ID),'scope':en('范围',['SHOP','PLATFORM']),'bannerUrl':URL,'startsAt':TIME,'endsAt':TIME,'serverTime':TIME,'status':en('状态',['DRAFT','SCHEDULED','ACTIVE','ENDED','DISABLED']),'products':arr(ref('ProductCard'),'参与商品',hi=500),'skus':arr(ref('ActivitySku'),'限价限量',lo=1,hi=500),'version':VER})
obj('MessageTarget',{'type':en('按类型路由，禁止任意可执行URL',['ORDER','AFTERSALE','POINTS','NONE']),'id':nullable(ID)})
obj('Message',{'messageId':ID,'title':NAME,'content':st('纯文本','订单已发货，可以查看物流。',hi=2000),'type':en('类型',['ORDER','AFTERSALE','POINTS_EXPIRY','SYSTEM']),'createdAt':TIME,'readAt':nullable(TIME),'target':ref('MessageTarget')})
MERCHANT_MESSAGE_SCOPE=en('消息归属范围',['ORDER','AFTERSALE'])
obj('MerchantMessage',{'messageId':ID,'scope':MERCHANT_MESSAGE_SCOPE,'eventCode':st('业务事件代码','APPLICATION_SUBMITTED',hi=48),'title':st('消息标题','收到新的售后申请',hi=120),'content':st('纯文本','申请已记录，请在处理时限内审核。',hi=2000),'targetType':MERCHANT_MESSAGE_SCOPE,'targetId':ID,'createdAt':TIME,'read':flag('当前员工已读',False)})
obj('MerchantMessagePage',{'list':arr(ref('MerchantMessage'),'当前页消息'),'total':COUNT,'pages':COUNT,'pageNum':num('当前页',lo=1,hi=500),'pageSize':num('每页条数',20,lo=1,hi=100)})
obj('MerchantMessageUnread',{'orders':nullable(COUNT),'aftersales':nullable(COUNT),'total':COUNT},d='无该业务权限时对应计数为null；总数仅包含有权限的范围')
obj('MerchantMessageRead',{'scope':MERCHANT_MESSAGE_SCOPE,'ids':arr(ID,'待标记的消息ID，最多100条'),'all':flag('当前范围内全部标记已读',False)},['scope'],d='指定ids或all=true；标记全部时不得同时传入非空ids')
obj('ReadMessages',{'ids':arr(ID,'all=true时必须为空'),'all':flag('仅本人收件箱',False)})
obj('MessagePage',{'list':arr(ref('Message'),'本人可见消息'),'total':COUNT,'pageNum':COUNT,'pageSize':COUNT,'pages':COUNT,'unreadCount':COUNT})
obj('MessageUnreadCount',{'unreadCount':COUNT})
obj('FavoriteSet',{'spuId':ID,'selected':flag('显式目标状态，重复设置幂等')})
obj('FavoriteResult',{'spuId':ID,'selected':flag('最终收藏状态')})
obj('Invoice',{'type':en('课设发票申请/测试凭证',['NONE','ORDINARY','VAT']),'title':NAME,'taxNumber':st('税号','EXAMPLE123456789',hi=30),'bankName':NAME,'bankAccount':st('银行账号','0000000000000000',hi=40),'companyAddress':st('注册地址','示例路1号',hi=200),'companyPhone':st('公司电话','01000000000',hi=30)},['type'],d='NONE不带其余字段；ORDINARY必填title,taxNumber；VAT全部字段必填。')
obj('QuoteInput',{'cartItemIds':arr(ID,'属于本人且不重复',lo=1),'addressId':ID,'platformCouponId':ID,'shopCouponIds':dict(type='object',description='店铺ID到券实例ID映射，每店至多一张',propertyNames={'pattern':r'^[1-9][0-9]{0,18}$'},additionalProperties=ID,maxProperties=100,examples=[{'1001':'2001'}]),'couponId':{**ID,'deprecated':True,'description':'兼容v0.3单券实例，与platformCouponId/shopCouponIds互斥'},'points':COUNT,'remarksByShop':dict(type='object',description='店铺ID到备注',propertyNames={'pattern':r'^[1-9][0-9]{0,18}$'},additionalProperties=st('备注','请轻放',lo=0,hi=200),maxProperties=100),'invoice':ref('Invoice')},['cartItemIds','addressId'])
obj('Fees',{'goodsFee':FEE,'discountFee':FEE,'pointsFee':FEE,'freightFee':FEE,'payableFee':FEE},d='goodsFee-discountFee-pointsFee+freightFee=payableFee；优惠不抵运费。')
obj('Allocation',{'orderItemId':ID,'skuId':ID,'goodsFee':FEE,'shopCouponFee':FEE,'platformCouponFee':FEE,'pointsFee':FEE,'payableGoodsFee':FEE,'rewardPoints':COUNT})
obj('QuoteItem',{'skuId':ID,'name':NAME,'skuName':NAME,'count':num('数量',1,lo=1,hi=999),'unitPriceFee':FEE,'itemTotalFee':FEE,'imgUrl':URL,'availableStock':COUNT})
extend('QuoteShop','Fees',{'shopId':ID,'shopName':NAME,'items':arr(ref('QuoteItem'),'商品',lo=1)})
extend('Quote','Fees',{'quoteId':KEY,'createdAt':TIME,'expiresAt':TIME,'serverTime':TIME,'shops':arr(ref('QuoteShop'),'按店报价',lo=1),'availableCoupons':arr(ref('Coupon'),'候选券含不可用原因'),'availablePoints':COUNT,'pointsUsed':COUNT,'allocations':arr(ref('Allocation'),'预分摊，正式明细ID可预分配')})
obj('SubmitInput',{'quoteId':KEY})
obj('TradeOrder',{'orderId':ID,'shopId':ID,'payableFee':FEE})
obj('TradeCreated',{'tradeId':ID,'paymentGroupId':KEY,'payableFee':FEE,'expiresAt':TIME,'status':PAY,'orders':arr(ref('TradeOrder'),'子单',lo=1)})
obj('PaymentChannel',{'code':CHANNEL,'enabled':flag('可用'),'mode':en('模式',['TEST','SANDBOX','LIVE']),'unavailableReason':nullable(TEXT),'requiresPaymentPassword':flag('余额渠道必须true',False)})
obj('PaymentGroup',{'paymentGroupId':KEY,'tradeId':ID,'status':PAY,'payableFee':FEE,'currency':en('账本币种',['CNY']),'expiresAt':TIME,'serverTime':TIME,'channels':arr(ref('PaymentChannel'),'四渠道，不可用给原因',lo=4,hi=4),'version':VER,'orderIds':arr(ID,'子单',lo=1)})
obj('PaymentAction',{'type':en('前端动作',['QR','REDIRECT']),'url':st('QR是渠道原始内容；REDIRECT只接受HTTPS/本机HTTP','morrow-test://non-payable/example',hi=2000)})
obj('PaymentAttemptInput',{'channel':CHANNEL,'paymentPassword':PWD},['channel'],d='仅BALANCE必填paymentPassword，其余渠道禁止传。')
obj('PaymentAttempt',{'attemptId':KEY,'paymentGroupId':KEY,'status':PAY,'channel':CHANNEL,'action':nullable(ref('PaymentAction')),'expiresAt':TIME,'failureReason':nullable(TEXT),'paidFee':nullable(FEE),'paidAt':nullable(TIME),'mode':en('模式',['TEST','SANDBOX','LIVE'])},['attemptId','paymentGroupId','status','channel','expiresAt','mode'])
obj('CloseGroupInput',{'version':VER,'reason':st('关闭原因','修改地址重新结算',hi=200)})
obj('CloseGroupResult',{'paymentGroupId':KEY,'status':PAY,'canRequote':flag('已确认所有旧尝试未扣款且关闭才true',False),'replacementQuoteId':nullable(KEY)})
obj('OrderItem',{'orderItemId':ID,'spuId':ID,'skuId':ID,'spuName':NAME,'skuName':NAME,'pic':URL,'count':num('购买量',1,lo=1,hi=999),'price':FEE,'spuTotalAmount':FEE,'paidGoodsFee':nullable(FEE),'refundedFee':nullable(FEE),'refundedQuantity':nullable(COUNT),'refundableFee':nullable(FEE),'refundableQuantity':nullable(COUNT),'afterSaleUnavailableReason':nullable(TEXT),'reviewable':flag('可主评'),'appendReviewable':flag('可追评')})
ACTIONS=arr(en('允许动作',['PAY','CANCEL_UNPAID','CANCEL_PAID','CONFIRM_RECEIPT','APPLY_AFTERSALE','REVIEW','APPEND_REVIEW','CHANGE_ADDRESS','VIEW_LOGISTICS','DELETE_RECORD','SHIP']),'服务端按登录身份、租户/店铺归属、权限、订单状态和版本计算；SHIP 仅可能由商家订单响应提供，消费者端不得据此开放发货操作',hi=20)
obj('OrderSummary',{'orderId':ID,'paymentGroupId':nullable(KEY),'shopId':ID,'shopName':NAME,'status':ORDER,'isPayed':nullable(num('消费者旧投影支付标记；商家摘要不提供，动作仍以服务端允许动作和权威支付事实为准',1,lo=0,hi=1)),'actualTotal':nullable(FEE),'actualTotalUnavailableReason':nullable(TEXT),'paymentUnavailableReason':nullable(TEXT),'afterSaleEligible':nullable(flag('服务端汇总售后资格')),'refundableFee':nullable(FEE),'refundableQuantity':nullable(COUNT),'afterSaleUnavailableReason':nullable(TEXT),'total':FEE,'totalNum':COUNT,'createTime':TIME,'orderItems':arr(ref('OrderItem'),'商品快照',lo=1),'version':VER,'availableActions':ACTIONS,'cancelRefundStatus':nullable(en('已付取消退款状态',['PENDING','REFUNDING','COMPLETED','FAILED']))},['orderId','paymentGroupId','shopId','shopName','status','actualTotal','actualTotalUnavailableReason','paymentUnavailableReason','afterSaleEligible','refundableFee','refundableQuantity','afterSaleUnavailableReason','total','totalNum','createTime','orderItems','version','availableActions','cancelRefundStatus'])
S['OrderSummary']['allOf']=[{'if':{'required':['actualTotal'],'properties':{'actualTotal':{'type':'null'}}},'then':{'properties':{'actualTotalUnavailableReason':{'type':'string','minLength':1}}},'else':{'properties':{'actualTotalUnavailableReason':{'type':'null'}}}}]
extend('OrderAllocationSnapshot','Allocation',{'shopCouponFee':nullable(FEE),'platformCouponFee':nullable(FEE),'pointsFee':nullable(FEE),'rewardPoints':nullable(COUNT),'unavailableReason':nullable(TEXT)},d='只读行结算快照；从未记录的分项或奖励为null，不代表实际付款或已发奖励。')
S['OrderAllocationSnapshot']['allOf']=[{'if':{'anyOf':[{'required':[field],'properties':{field:{'type':'null'}}} for field in ['shopCouponFee','platformCouponFee','pointsFee','rewardPoints']]},'then':{'properties':{'unavailableReason':{'type':'string','minLength':1}}}}]
obj('OrderAddressSnapshot',{'consignee':nullable(st('订单历史收件人原文；不是可编辑地址','林同学',lo=0,hi=500)),'mobile':nullable(st('订单快照电话原文','13800000000',lo=0,hi=100)),'provinceId':nullable(ID),'cityId':nullable(ID),'areaId':nullable(ID),'province':nullable(TEXT),'city':nullable(TEXT),'area':nullable(TEXT),'addr':nullable(TEXT),'postCode':nullable(TEXT),'unavailableReason':nullable(TEXT)},d='不可变订单地址快照，与实时Address的addrId/default/version无关；历史未保存的地区ID为null并说明原因。')
S['OrderAddressSnapshot']['allOf']=[{'if':{'anyOf':[{'required':[field],'properties':{field:{'type':'null'}}} for field in ['provinceId','cityId','areaId']]},'then':{'properties':{'unavailableReason':{'type':'string','minLength':1}}}}]
extend('OrderDetail','OrderSummary',{'payTime':nullable(TIME),'deliveryTime':nullable(TIME),'finallyTime':nullable(TIME),'cancelTime':nullable(TIME),'orderAddr':nullable(ref('OrderAddressSnapshot')),'fees':nullable(ref('Fees')),'allocations':arr(ref('OrderAllocationSnapshot'),'校验行归属、数量及金额合计后的只读分摊；无证据时空数组并说明原因'),'invoice':nullable(ref('Invoice')),'remarks':nullable(TEXT),'unavailableReasons':dict(type='object',description='动作或快照字段名到不可用原因；禁止用商品标价、实时地址或0补未知快照',additionalProperties=TEXT),'logistics':ref('Logistics')})
S['OrderDetail']['allOf']=deepcopy(S['OrderSummary']['allOf'])
for field in ['fees','invoice','remarks','orderAddr']:
    S['OrderDetail']['allOf'].append({'if':{'properties':{field:{'type':'null'}},'required':[field]},'then':{'properties':{'unavailableReasons':{'required':[field],'properties':{field:{'type':'string','minLength':1}}}}}})

obj('CancelInput',{'version':VER,'reason':st('取消原因','暂时不需要',hi=200)})
obj('CancelResult',{'orderId':ID,'status':ORDER,'refundId':nullable(REFUND_ID),'paymentGroupId':nullable(KEY),'requiresRequote':flag('剩余子单需确认新报价',False),'replacementQuoteId':nullable(KEY),'operationState':en('操作状态',['COMPLETED','PROCESSING','UNKNOWN'])})
obj('AddressChange',{'addressId':ID,'version':VER,'reason':st('原因','修正收件地址',hi=200)})
obj('LogisticsEvent',{'time':TIME,'status':en('物流状态',['CREATED','COLLECTED','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED','EXCEPTION']),'description':st('轨迹文字','到达示例分拨中心',hi=500),'location':st('城市/网点','西安示例网点',lo=0)})
obj('Logistics',{'carrierCode':nullable(st('承运商代码','YTO',hi=32)),'carrierName':nullable(NAME),'trackingNumber':nullable(st('运单号','TEST202611290001',hi=80)),'mode':nullable(en('清楚标识测试/真实',['TEST','LIVE'])),'status':en('物流状态',['CREATED','COLLECTED','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED','EXCEPTION','UNAVAILABLE']),'events':arr(ref('LogisticsEvent'),'时间倒序'),'updatedAt':nullable(TIME),'unavailableReason':nullable(TEXT)})
S['Logistics']['allOf']=[{'if':{'required':['status'],'properties':{'status':{'const':'UNAVAILABLE'}}},'then':{'required':['unavailableReason'],'properties':{'carrierCode':{'type':'null'},'carrierName':{'type':'null'},'trackingNumber':{'type':'null'},'mode':{'type':'null'},'events':{'maxItems':0},'updatedAt':{'type':'null'},'unavailableReason':{'type':'string','minLength':1}}},'else':{'properties':{'carrierCode':{'type':'string'},'carrierName':{'type':'string'},'trackingNumber':{'type':'string'},'mode':{'enum':['TEST','LIVE']},'updatedAt':{'type':'string','format':'date-time'}}}}]
obj('Carrier',{'carrierCode':st('承运商代码','YTO',hi=32),'name':NAME,'trackingPattern':st('客户端仅提示，服务端再校验','^[A-Za-z0-9]{8,40}$',hi=200),'enabled':flag('可选')})
obj('AftersaleReason',{'code':en('原因',['QUALITY','NOT_AS_DESCRIBED','WRONG_ITEM','NOT_RECEIVED','CHANGE_MIND','SIZE','OTHER']),'label':NAME,'requiresEvidence':flag('要求凭证',False),'allowRefundFreight':flag('允许申请运费退款',False)})
obj('EligibilityItem',{'orderItemId':ID,'spuId':ID,'name':NAME,'imgUrl':URL,'refundableFee':nullable(FEE),'refundableQuantity':nullable(COUNT),'allowedTypes':arr(en('类型',['REFUND_ONLY','RETURN_REFUND']),'可申请类型',hi=2),'sevenDayEligible':flag('满足七天资格'),'reasonOptions':arr(ref('AftersaleReason'),'可选原因',hi=30),'unavailableReason':nullable(TEXT)})
S['EligibilityItem']['allOf']=[{'if':{'anyOf':[{'required':[field],'properties':{field:{'type':'null'}}} for field in ['refundableFee','refundableQuantity']]},'then':{'properties':{'allowedTypes':{'maxItems':0},'unavailableReason':{'type':'string','minLength':1}}}}]
obj('AftersaleEligibility',{'orderId':ID,'items':arr(ref('EligibilityItem'),'逐明细资格',lo=1),'refundableFreightFee':FEE,'deadline':nullable(TIME),'serverTime':TIME,'version':VER})
obj('AftersaleLine',{'orderItemId':ID,'quantity':num('退数量',1,lo=1,hi=999),'refundGoodsFee':FEE})
obj('AftersaleApply',{'orderId':ID,'items':arr(ref('AftersaleLine'),'部分明细/数量，不重复',lo=1),'type':en('类型',['REFUND_ONLY','RETURN_REFUND']),'reasonCode':S['AftersaleReason']['properties']['code'],'description':TEXT,'refundFreightFee':FEE,'evidenceFileIds':arr(ID,'READY凭证',hi=9),'version':VER})
obj('TimelineEvent',{'time':TIME,'code':st('事件代码','APPLICATION_SUBMITTED',hi=50),'title':NAME,'content':TEXT,'actorType':en('操作者',['CONSUMER','MERCHANT','PLATFORM','SYSTEM'])})
obj('ReturnInfo',{'method':en('方式',['SELF_SEND','PICKUP']),'carrierCode':st('承运商','YTO',hi=32),'trackingNumber':st('运单','TEST202611290001',hi=80),'pickupAppointmentId':nullable(ID)},['method'])
AFTERSALE_REFUND_ID=st('售后退款引用。尚无编号时返回 null。现金退款用正 Long 的十进制字符串。零现金权益结算保留 zero- 前缀和原授权号，当前为 zero- 加 36 字符 UUID，共 41 字符。零现金引用仅展示，不能用于支付退款查询或重试。','9301',hi=85,pattern=r'^(?:[1-9][0-9]{0,18}|zero-[A-Za-z0-9_-]{1,80})$')
obj('Aftersale',{'aftersaleId':ID,'orderId':ID,'shopId':ID,'status':AFTER,'type':en('类型',['REFUND_ONLY','RETURN_REFUND']),'items':arr(ref('AftersaleLine'),'明细',lo=1),'refundGoodsFee':FEE,'refundFreightFee':FEE,'refundTotalFee':FEE,'reasonCode':S['AftersaleReason']['properties']['code'],'description':TEXT,'evidence':arr(ref('FileInfo'),'凭证',hi=9),'createdAt':TIME,'reviewDeadline':TIME,'returnAddress':nullable(ref('Address')),'returnInfo':nullable(ref('ReturnInfo')),'timeline':arr(ref('TimelineEvent'),'时间正序',hi=200),'refundId':nullable(AFTERSALE_REFUND_ID),'availableActions':arr(en('动作',['CANCEL','SEND_RETURN','BOOK_PICKUP','REQUEST_PLATFORM','RETRY_REFUND']),'服务端资格',hi=5),'rejectionReason':nullable(TEXT),'version':VER})
obj('RightsSettlement',{'status':en('零现金权益补偿状态',['COMPLETED','PENDING','UNKNOWN']),'refundedPoints':nullable(COUNT),'reversedRewardPoints':nullable(COUNT),'returnedCouponIds':nullable(arr(ID,'原覆盖全部退净后返券'))})
S['Aftersale']['properties']['rightsSettlement']=ref('RightsSettlement')
S['Aftersale']['properties']['inspectionEvidence']=arr(ref('FileInfo'),'仅本店商家售后详情返回的退货验货凭证；消费者响应省略此字段',hi=9)
obj('ReturnSubmit',{'carrierCode':st('承运商','YTO',hi=32),'trackingNumber':st('运单号','TEST202611290001',lo=8,hi=80),'version':VER})
obj('PickupInput',{'addressId':ID,'timeSlotId':ID,'version':VER})
obj('PickupSlot',{'timeSlotId':ID,'startsAt':TIME,'endsAt':TIME,'available':flag('可预约')})
obj('PickupResult',{'appointmentId':ID,'aftersaleId':ID,'timeSlotId':ID,'requestKey':st('本人预约原幂等键；仅用于恢复原请求','pickup_20261210_0001',lo=16,hi=128,pattern=r'^[A-Za-z0-9_-]{16,128}$'),'status':en('状态',['PENDING','BOOKED','CANCELLED','FAILED']),'startsAt':TIME,'endsAt':{**TIME,'examples':['2026-11-29T04:00:00Z']},'address':ref('Address'),'logistics':ref('Logistics')})
obj('Refund',{'refundId':REFUND_ID,'aftersaleId':nullable(ID),'orderId':ID,'amountFee':FEE,'currency':en('币种',['CNY']),'channel':CHANNEL,'status':en('退款状态',['PENDING','PROCESSING','SUCCEEDED','FAILED','UNKNOWN']),'refundedPoints':COUNT,'reversedRewardPoints':COUNT,'returnedCouponIds':arr(ID,'券覆盖全部订单退净才返还'),'createdAt':TIME,'completedAt':nullable(TIME),'failureReason':nullable(TEXT)})
for _field in ('refundedPoints','reversedRewardPoints','returnedCouponIds'):
    S['Refund']['properties'][_field]=nullable(S['Refund']['properties'][_field])
S['Refund']['properties']['marketingCompensationStatus']=en('权益补偿独立于资金结果；未确认时积分/返券为null，纯现金为NOT_REQUIRED',['NOT_REQUIRED','PENDING','UNKNOWN','COMPLETED'])
obj('ReviewPublic',{'reviewId':ID,'spuId':ID,'nickname':st('匿名时为匿名用户','林同学',hi=20),'avatarUrl':nullable(URL),'rating':num('商品评分',5,lo=1,hi=5),'content':st('主评价','商品与描述一致，包装完整，日常使用方便。',hi=500),'images':arr(URL,'公开图片',hi=9),'createdAt':TIME,'merchantReply':nullable(TEXT),'appendContent':nullable(TEXT),'likeCount':COUNT,'liked':flag('当前用户点赞')})
obj('ReviewCreate',{'orderItemId':ID,'rating':num('商品评分',5,lo=1,hi=5),'logisticsRating':num('物流评分',5,lo=1,hi=5),'serviceRating':num('服务评分',5,lo=1,hi=5),'content':st('主评1—500字','商品与描述一致，包装完整，使用方便。',hi=500),'imageFileIds':arr(ID,'最多9图',hi=9),'anonymous':flag('匿名',False)},['orderItemId','rating','content','imageFileIds','anonymous'])
obj('ReviewContentCheck',{'content':st('评价草稿1–500字','商品与描述一致，包装完整。',lo=1,hi=500)})
obj('ReviewContentChecked',{'blocked':flag('草稿是否命中内容审核规则',False)})
obj('ReviewAppend',{'content':st('主评后30天内仅一次','使用一周后体验仍然很好。',hi=500),'imageFileIds':arr(ID,'最多9张',hi=9),'version':VER})
extend('ReviewMine','ReviewPublic',{'orderItemId':ID,'status':en('审核状态',['PENDING','APPROVED','REJECTED']),'rejectionReason':nullable(TEXT),'rewardEligible':flag('20字或至少1图且审核合格'),'rewardGranted':flag('每明细只发5分一次',False),'canAppend':flag('可追评'),'appendDeadline':TIME,'version':VER})
obj('ReviewReport',{'reason':en('举报原因',['SPAM','ABUSE','FALSE_CONTENT','PRIVACY','OTHER']),'description':TEXT})
obj('ReviewReply',{'reply':st('商家回复','感谢你的评价。',hi=500),'version':VER})
obj('ReviewDelete',{'version':VER},['version'],d='本人评价删除请求；版本来自本人评价列表')
obj('ReviewDeleted',{'reviewId':ID,'deleted':flag('逻辑删除已生效'),'version':VER},d='逻辑删除确认；重复携带原版本或返回版本可恢复同一结果')
obj('ShopApplicationWrite',{'shopName':st('店名','校园数码店',lo=2,hi=30),'contactName':st('负责人','周同学',lo=2,hi=20),'contactPhone':PHONE,'categoryIds':arr(ID,'平台叶子分类',lo=1,hi=20),'description':TEXT,'businessAddress':st('经营地址','示例路1号',lo=5,hi=200),'qualificationFileIds':arr(ID,'仅本人及审核员可见',lo=1,hi=9),'version':VER})
extend('ShopApplication','ShopApplicationWrite',{'applicationId':ID,'status':en('申请状态',['DRAFT','SUBMITTED','APPROVED','REJECTED']),'submittedAt':nullable(TIME),'decisionAt':nullable(TIME),'rejectionReason':nullable(TEXT),'shopId':nullable(ID)})
obj('ApplicationDecision',{'decision':en('决定',['APPROVE','REJECT']),'reason':TEXT,'version':VER,'merchantAccount':ref('EmployeeAccountWrite')},['decision','reason','version'],d='APPROVE必填merchantAccount且同申请仅开户一次；REJECT必填reason；不返回明文密码。')
obj('ProductAttrWrite',{'attrId':ID,'name':NAME,'value':st('属性值','黑色',hi=255),'saleAttribute':flag('销售属性；每SPU至多两种')})
obj('SkuWrite',{'skuId':ID,'skuName':NAME,'properties':st('销售属性组合，SPU内唯一','颜色:黑色;款式:标准款',hi=500),'priceFee':FEE,'marketPriceFee':FEE,'initialStock':COUNT,'imgFileId':ID,'merchantCode':st('本店唯一编码','MR-001',hi=64)},['skuName','properties','priceFee','marketPriceFee','initialStock','merchantCode'])
S['SkuWrite']['properties'].update(
    weightKg=nullable(st('单件重量（kg）；省略时保留，null 清空','0.5',hi=16,pattern=MEASURE_DECIMAL)),
    volumeM3=nullable(st('单件体积（m³）；省略时保留，null 清空','0.01',hi=16,pattern=MEASURE_DECIMAL)))
obj('ProductWrite',{'name':st('商品名','无线头戴式耳机',hi=100),'sellingPoint':st('卖点','适合日常通勤',lo=0,hi=80),'categoryId':ID,'shopCategoryId':ID,'brandId':nullable(ID),'originPlace':nullable(st('商品产地','陕西',hi=80)),'launchDate':nullable(DATE),'mainImgFileId':ID,'imageFileIds':arr(ID,'包含主图，最多9张',lo=1,hi=9),'detail':st('清洗富文本','商品使用说明',lo=0,hi=100000),'spuAttrValues':arr(ref('ProductAttrWrite'),'属性'),'skuList':arr(ref('SkuWrite'),'SKU组合唯一',lo=1,hi=500),'seq':num('排序',1,hi=999999),'supportsSevenDay':flag('七天无理由')},['name','sellingPoint','categoryId','shopCategoryId','mainImgFileId','imageFileIds','detail','spuAttrValues','skuList','seq','supportsSevenDay'],d='新建initialStock生效；更新不能覆盖在库/预占，走库存调整；起售价/总库存服务端计算。')
extend('ProductUpdate','ProductWrite',{'spuId':ID,'version':VER},S['ProductWrite']['required']+['spuId','version'],d='产地及上市日期省略时保持原值，传null清除。')
extend('ProductAdmin','ProductDetail',{'reviewStatus':en('审核',['DRAFT','PENDING','APPROVED','REJECTED']),'reviewReason':nullable(TEXT),'version':VER,'updatedAt':TIME})
obj('ProductStatusInput',{'spuId':ID,'version':VER,'status':num('1上架0下架',1,hi=1),'reason':TEXT})
obj('CategoryWrite',{'name':st('分类名','耳机音响',hi=255),'parentId':ROOT,'seq':num('排序',1,hi=999999),'imgFileId':nullable(ID),'status':STATUS,'scope':en('归属',['SHOP','PLATFORM'])})
extend('CategoryUpdate','CategoryWrite',{'categoryId':ID,'version':VER})
obj('AttributeWrite',{'name':NAME,'categoryIds':arr(ID,'适用分类'),'type':en('属性类型',['BASIC','SALE']),'values':arr(st('属性值','黑色'), '候选值',lo=1),'searchable':flag('可筛选'),'status':STATUS})
extend('Attribute','AttributeWrite',{'attrId':ID,'version':VER})
obj('BrandWrite',{'name':NAME,'firstLetter':st('首字母','M',hi=1,pattern=r'^[A-Z]$'),'logoFileId':ID,'categoryIds':arr(ID,'可空，不强制绑定分类'),'seq':num('排序',1,hi=999999),'status':STATUS})
extend('Brand','BrandWrite',{'brandId':ID,'logoUrl':URL,'version':VER})
obj('Inventory',{'skuId':ID,'spuId':ID,'name':NAME,'skuName':NAME,'actualStock':COUNT,'reservedStock':COUNT,'availableStock':COUNT,'version':VER})
obj('StockAdjustment',{'skuId':ID,'delta':num('有符号在库变化，非0；在库不得小于有效预占',10,lo=-2147483647,hi=2147483647,**{'not':{'const':0}}),'kind':en('补充/盘点',['REPLENISH','COUNT_GAIN','COUNT_LOSS']),'reason':st('调整原因','到货入库',hi=200),'version':VER},d='REPLENISH/COUNT_GAIN只正数；COUNT_LOSS只负数；不得手工修改预占。')
obj('InventoryLedger',{'entryId':ID,'skuId':ID,'businessId':KEY,'kind':en('事件',['RESERVE','RELEASE','PAY_DEDUCT','REFUND_RESTOCK','REPLENISH','COUNT_GAIN','COUNT_LOSS']),'actualDelta':num('在库变化',10,lo=-2147483647,hi=2147483647),'reservedDelta':num('预占变化',0,lo=-2147483647,hi=2147483647),'actualAfter':COUNT,'reservedAfter':COUNT,'createdAt':TIME,'reason':TEXT})
obj('ShipInput',{'orderId':ID,'carrierCode':st('承运商','YTO',hi=32),'trackingNumber':st('运单号','TEST202611290001',lo=8,hi=80),'version':VER})
obj('InspectionLine',{'orderItemId':ID,'quantity':num('收到数量',1,lo=1,hi=999),'resellableQuantity':COUNT})
obj('ReturnInspection',{'received':flag('确已收到'),'resellable':flag('可再售'),'receivedQuantities':arr(ref('InspectionLine'),'逐明细',lo=1),'evidenceFileIds':arr(ID,'验货凭证',hi=9),'remark':TEXT,'version':VER})
obj('Arbitration',{'decision':en('裁定',['APPROVE_RETURN','APPROVE_REFUND','REJECT']),'reason':st('裁定理由','依据订单凭证同意退货',hi=500),'refundGoodsFee':FEE,'refundFreightFee':FEE,'version':VER})
obj('ShopSettings',{'shopId':ID,'shopName':NAME,'logoFileId':nullable(ID),'description':TEXT,'contactPhone':PHONE,'businessAddress':st('经营地址','示例路1号',hi=200),'returnAddressId':ID,'businessStatus':en('经营状态',['NOT_OPEN','OPEN','CLOSED']),'version':VER})
obj('ShopSettingsUpdate',{'shopName':NAME,'logoFileId':nullable(ID),'description':TEXT,'contactPhone':PHONE,'businessAddress':st('经营地址','示例路1号',hi=200),'returnAddressId':ID,'version':VER})
obj('FreightRegion',{'provinceIds':arr(ID,'省份',lo=1),'fixedFee':FEE})
obj('FreightMeasurement',{'mode':en('按重量（kg）或体积（m³）',['WEIGHT','VOLUME']),'unitSize':st('十进制计费步长','0.5',hi=16,pattern=MEASURE_DECIMAL),'unitFee':num('每步附加费，人民币整数分',120,lo=1,hi=1000000000000)})
obj('FreightRule',{'defaultFee':FEE,'regions':arr(ref('FreightRegion'),'省份不能重复'),'freeThresholdFee':nullable(FEE),'version':VER},d='按各店券前活动后商品额判断包邮，未匹配省份用defaultFee。')
S['FreightRule']['properties']['measurement']=nullable(ref('FreightMeasurement'))
obj('CouponWrite',{'name':NAME,'scope':en('范围',['SHOP','PLATFORM']),'thresholdFee':FEE,'discountFee':FEE,'totalQuantity':num('总量',100,lo=1,hi=2147483647),'perUserLimit':num('限领',1,lo=1,hi=100),'startsAt':TIME,'expiresAt':TIME,'eligibleSpuIds':arr(ID,'空表示范围内全部商品',hi=1000)})
extend('CouponUpdate','CouponWrite',{'couponId':ID,'version':VER})
obj('ActivitySkuWrite',{'skuId':ID,'activityPriceFee':FEE,'activityStock':COUNT,'perUserLimit':num('每SKU每人限购',2,lo=1,hi=999)})
obj('ActivityWrite',{'name':NAME,'bannerFileId':ID,'startsAt':TIME,'endsAt':TIME,'skus':arr(ref('ActivitySkuWrite'),'价格/库存/限购',lo=1,hi=500)})
extend('ActivityUpdate','ActivityWrite',{'activityId':ID,'version':VER})
obj('EmployeeWrite',{'nickName':st('员工昵称','运营同学',hi=20),'code':st('本租户唯一员工编号；不填写时省略','EMP001',hi=32),'phoneNum':PHONE,'roleIds':arr(ID,'角色',hi=50),'status':STATUS},['nickName','roleIds','status'])
extend('Employee','EmployeeWrite',{'employeeId':ID,'accountName':nullable(ACCOUNT),'avatarUrl':nullable(URL),'lastLoginAt':nullable(TIME),'version':VER})
extend('EmployeeUpdate','EmployeeWrite',{'employeeId':ID,'version':VER})
obj('EmployeeAccountWrite',{'userName':ACCOUNT,'password':SECRET,'status':STATUS,'version':VER},d='商家密码4—16字母数字下划线且非纯数字，平台6—16；不得返回密码。')
obj('EmployeeAccountUpdate',{'employeeId':ID,'userName':ACCOUNT,'password':SECRET,'status':STATUS,'version':VER},['employeeId','userName','status','version'],d='不修改密码时省略password；禁止返回旧密码；改密/禁用使会话失效。')
obj('RoleWrite',{'roleName':st('角色名','订单客服',hi=50),'remark':TEXT,'menuIds':arr(ID,'菜单',hi=500),'menuPermissionIds':arr(ID,'按钮/API资源',hi=1000),'status':STATUS})
extend('Role','RoleWrite',{'roleId':ID,'version':VER})
obj('MenuWrite',{'parentId':ROOT,'name':st('唯一路由名','MerchantOrders'),'title':NAME,'path':st('站内路径','/merchant/orders',hi=200,pattern=r'^/(?!/)[A-Za-z0-9_/:.-]*$'),'component':st('前端白名单组件标识，不接受脚本URL','orders/index',hi=200),'permission':st('权限代码','order:read'),'hidden':num('0显示1隐藏',0,hi=1),'seq':num('排序',1,hi=999999),'status':STATUS,'sysType':num('1商家2平台',1,enum=[1,2])})
extend('Menu','MenuWrite',{'menuId':ID,'version':VER,'children':arr(ref('Menu'),'子节点',hi=500)})
obj('PermissionWrite',{'menuId':ID,'name':NAME,'method':en('HTTP方法',['GET','POST','PUT','PATCH','DELETE']),'path':st('网关路径匹配模式','/mall4cloud_order/m/order/page',hi=300),'permission':st('唯一权限码','order:read'),'sysType':num('1商家2平台',1,enum=[1,2])})
extend('Permission','PermissionWrite',{'menuPermissionId':ID,'version':VER})
obj('PermissionSession',{'sysType':num('身份',1,enum=[0,1,2]),'tenantId':ROOT,'employeeId':ID,'roleIds':arr(ID,'角色',hi=50),'menus':arr(ref('Menu'),'当前身份启用授权菜单',hi=500),'permissions':arr(st('权限码','order:read'),'按钮/API',hi=1000),'permissionVersion':VER})
obj('Dashboard',{'pendingOrders':num('商家待发货订单数；平台返回0',10,hi=2147483647),'pendingAftersales':num('商家待处理售后数；平台待仲裁售后数',10,hi=2147483647),'pendingApplications':num('平台待审核入驻申请数；商家返回0',10,hi=2147483647),'pendingProducts':num('商家停用待上架商品数；平台待审核商品数',10,hi=2147483647),'unrepliedReviews':num('商家待回复评价数；平台待审核评价数',10,hi=2147483647),'recentOrders':arr(ref('OrderSummary'),'最近订单',hi=5),'recentApplications':arr(ref('ShopApplication'),'最近入驻',hi=5),'generatedAt':TIME})
obj('MonitorService',{'service':st('服务名','mall4cloud_product'),'status':en('状态',['UP','DOWN','DEGRADED','UNKNOWN']),'responseTimeMs':num('耗时毫秒',35,hi=3600000),'checkedAt':TIME,'message':st('不含凭据/连接串摘要','运行正常',lo=0,hi=500)})
obj('AuditLog',{'auditId':ID,'actorId':ID,'sysType':num('身份',2,enum=[0,1,2]),'tenantId':ROOT,'action':st('动作码','product:review'),'resourceType':st('资源类型','PRODUCT',hi=50),'resourceId':st('实际业务资源ID','1101',hi=128),'result':en('结果',['SUCCEEDED','REJECTED','FAILED']),'reason':TEXT,'requestId':KEY,'createdAt':TIME})
obj('ConfigWrite',{'key':st('服务端白名单配置键','site.name'),'value':st('非敏感值；按key再次校验','鑫动商城',hi=5000),'description':TEXT,'version':VER})
extend('Config','ConfigWrite',{'updatedAt':TIME})
obj('MemberAdmin',{'userId':ID,'nickname':st('昵称','林同学',hi=20),'maskedPhone':st('脱敏手机号','138****0000',hi=20),'status':STATUS,'points':ref('PointsAccount'),'memberLevel':st('等级','普通会员',hi=30),'joinedAt':TIME,'version':VER})
obj('MemberUpdate',{'nickname':st('昵称','林同学',hi=20),'memberLevelId':ID,'status':STATUS,'reason':st('修改原因','用户申请修改',hi=200),'version':VER})
obj('HotSearchWrite',{'title':st('独立热搜标题','课程热搜',hi=100),'content':st('独立热搜词/内容','无线耳机',hi=30),'seq':num('排序',1,hi=999999),'status':STATUS},d='title和content分别必填、trim后非空；标题最多100字，热搜词/内容最多30字。')
extend('HotSearchUpdate','HotSearchWrite',{'hotSearchId':ID,'version':VER})
obj('BannerWrite',{'title':NAME,'imgFileId':ID,'targetType':en('目标',['PRODUCT','SHOP','ACTIVITY']),'targetId':ID,'seq':num('排序',1,hi=999999),'status':STATUS,'startsAt':TIME,'endsAt':TIME})
extend('BannerUpdate','BannerWrite',{'imgId':ID,'version':VER})
obj('NoticeWrite',{'title':NAME,'content':st('公告清洗富文本','欢迎使用鑫动商城。',hi=10000),'startsAt':TIME,'endsAt':TIME,'status':STATUS})
extend('Notice','NoticeWrite',{'noticeId':ID,'version':VER})
obj('ExchangeProduct',{'exchangeProductId':ID,'spuId':ID,'skuId':ID,'name':NAME,'imgUrl':URL,'pointsRequired':num('每件所需积分',1000,lo=1,hi=2147483647),'availableStock':COUNT,'perUserLimit':num('限兑',1,lo=1,hi=999),'status':STATUS,'version':VER})
obj('ExchangeWrite',{'skuId':ID,'pointsRequired':num('每件所需积分',1000,lo=1,hi=2147483647),'exchangeStock':COUNT,'perUserLimit':num('限兑',1,lo=1,hi=999),'status':STATUS})
obj('ExchangeOrderInput',{'exchangeProductId':ID,'quantity':num('数量',1,lo=1,hi=999),'addressId':ID})
obj('ExchangeOrder',{'exchangeOrderId':ID,'orderId':ID,'pointsUsed':COUNT,'freightFee':FEE,'freightPaymentGroupId':nullable(KEY),'status':en('状态',['WAIT_FREIGHT_PAYMENT','WAIT_SHIPMENT','SHIPPED','COMPLETED','CANCELLED']),'createdAt':TIME},d='专用积分订单；不叠券/现金折扣、不返消费积分；仅运费可收现金，取消返原批次积分。')
obj('Balance',{'balanceFee':FEE,'reservedFee':FEE,'currency':en('币种',['CNY']),'paymentPasswordSet':flag('已设支付密码')})
obj('BalanceEntry',{'entryId':ID,'businessId':KEY,'type':en('流水',['PAYMENT','REFUND','TEST_CREDIT']),'deltaFee':num('有符号整数分',-29900,lo=-1000000000000,hi=1000000000000),'balanceAfterFee':FEE,'createdAt':TIME})
obj('NormalizedPaymentEvent',{'eventId':KEY,'channel':CHANNEL,'providerTradeId':KEY,'paymentGroupId':KEY,'attemptId':KEY,'status':PAY,'amountFee':FEE,'currency':en('币种',['CNY']),'occurredAt':TIME,'mode':en('模式',['TEST','SANDBOX','LIVE'])},d='仅已验签/主动查证的渠道适配器内部输出，不对浏览器开放；不能冒充供应商原始回调。')
obj('NormalizedRefundEvent',{'eventId':KEY,'refundId':REFUND_ID,'providerRefundId':KEY,'status':en('状态',['PROCESSING','SUCCEEDED','FAILED','UNKNOWN']),'amountFee':FEE,'currency':en('币种',['CNY']),'occurredAt':TIME},d='仅已验签渠道适配器内部输出。')
extend('CouponMine','Coupon',{'couponInstanceId':ID,'instanceStatus':en('个人券状态',['AVAILABLE','RESERVED','USED','EXPIRED']),'reservedTradeId':nullable(ID),'usedAt':nullable(TIME)})
extend('ActivityPublic','Activity',{'status':en('公开活动不含草稿/停用',['SCHEDULED','ACTIVE','ENDED'])})
S['Menu']['properties']['permissions']=arr(ref('Permission'),'该节点可分配的按钮/API资源；商家只给本身份授权子集',hi=1000)
S['Menu']['required'].append('permissions')
obj('WechatBindInput',{'bindTicket':KEY,'phone':PHONE,'smsRequestId':KEY,'code':CODE})
obj('PhoneChangeInput',{'newPhone':PHONE,'oldSmsRequestId':KEY,'oldCode':CODE,'newSmsRequestId':KEY,'newCode':CODE,'version':VER})
S['SmsInput']['properties']['scene']['enum'].append('BIND_WECHAT')
obj('MemberLevel',{'memberLevelId':ID,'name':st('等级名','普通会员',hi=30),'status':STATUS})
obj('MemberPrice',{'memberLevelId':ID,'priceFee':FEE})
S['SkuWrite']['properties']['memberPrices']=arr(ref('MemberPrice'),'每等级显式会员价，未配置该等级则不享SKU会员价',hi=20)
S['Sku']['properties']['memberPriceFee']=nullable(FEE)
S['QuoteItem']['properties']['priceSource']=en('本次生效价来源',['BASE','MEMBER','ACTIVITY'])
S['QuoteItem']['required'].append('priceSource')
S['EligibilityItem']['properties']['refundablePoints']={**nullable(COUNT),'description':'积分退还尚无可核验台账，当前后端不返回此可选字段；省略或null均不表示0积分。'}
S['ShopSettings']['properties']['returnAddressId']=nullable(ID)

S["WechatLoginInput"]["properties"].pop("phoneProof",None)
obj('ReviewReportAdmin',{'reportId':ID,'reviewId':ID,'reporterUserId':ID,'reason':S['ReviewReport']['properties']['reason'],'description':TEXT,'status':en('处理状态',['PENDING','RESOLVED']),'decision':nullable(en('处理结论',['KEEP','HIDE'])),'resolutionReason':nullable(TEXT),'createdAt':TIME,'resolvedAt':nullable(TIME),'version':VER})
S['ProductAdmin']['properties']['editable']=ref('ProductWrite')
S['ProductAdmin']['required'].append('editable')
S['ProductAdmin']['description']='详情提供editable完整写入投影（文件ID、属性ID、品牌/店铺分类、SKU编码与会员价）；现有SKU的initialStock固定0，库存另读台账。列表也按本模型返回。'
obj('ReturnAddressWrite',{**deepcopy(S['AddressWrite']['properties']),'version':num('首次0，之后回传地址version',0,hi=2147483647)})
S['ShopApplicationWrite']['properties']['version']=num('首次直接提交0，已有草稿/申请回传version',0,hi=2147483647)
S['ShopApplication']['properties']['version']=VER
CONFIG_KEYS=['site.name','site.logoUrl','site.customerService','site.agreementVersion','site.privacyVersion']
for model in ['ConfigWrite','Config']:
    S[model]['properties']['key']['enum']=CONFIG_KEYS
S['SkuWrite']['properties']['initialStock']=deepcopy(S['SkuWrite']['properties']['initialStock'])
S['SkuWrite']['properties']['initialStock']['description']='仅新增SKU的首次在库；已有SKU更新必须0，禁止借此改库存'
obj('RequoteInput',{'paymentGroupId':KEY,'orderIds':arr(ID,'保留的未付子单，属于同一trade',lo=1),'addressId':ID,'platformCouponId':nullable(ID),'shopCouponIds':deepcopy(S['QuoteInput']['properties']['shopCouponIds']),'points':COUNT,'invoice':ref('Invoice'),'remarksByShop':deepcopy(S['QuoteInput']['properties']['remarksByShop']),'version':VER},['paymentGroupId','orderIds','addressId','version'])
S['Quote']['properties']['replacementOf']=nullable(KEY)
S['Quote']['required'].append('replacementOf')
S['FileCreate']['properties']['scene']['enum'].append('INVOICE')
extend('CouponPublic','Coupon',{},omit=('couponInstanceId','instanceStatus','unavailableReason'))
S['CouponPublic']['properties']['status']=en('只展示已发布模板',['SCHEDULED','ACTIVE','ENDED'])
S['Quote']['properties']['availableCoupons']=arr(ref('CouponMine'),'本人候选券实例，含资格和不可用原因')
S['Refund']['properties']['version']=VER
S['Refund']['required'].append('version')
S['ProductCard']['properties']['unavailableReason']=nullable(TEXT)
S['Invoice']['allOf']=[
    {'if':{'properties':{'type':{'const':'NONE'}}},'then':{'maxProperties':1}},
    {'if':{'properties':{'type':{'const':'ORDINARY'}}},'then':{'required':['title','taxNumber']}},
    {'if':{'properties':{'type':{'const':'VAT'}}},'then':{'required':['title','taxNumber','bankName','bankAccount','companyAddress','companyPhone']}}]
S['PaymentAttemptInput']['allOf']=[{'if':{'properties':{'channel':{'const':'BALANCE'}}},'then':{'required':['paymentPassword']},'else':{'not':{'required':['paymentPassword']}}}]
S['QuoteInput']['allOf']=[{'if':{'required':['couponId']},'then':{'not':{'anyOf':[{'required':['platformCouponId']},{'required':['shopCouponIds']}]}}}]
S['ReadMessages']['allOf']=[{'if':{'properties':{'all':{'const':True}}},'then':{'properties':{'ids':{'maxItems':0}}},'else':{'properties':{'ids':{'minItems':1}}}}]
S['FileInfo']['properties']['url']=nullable(URL)
S['FileInfo']['properties']['thumbnailUrl']=nullable(URL)
S['FileInfo']['description']='未READY时url可为null；私有文件使用短时签名URL。验货写操作的事务内响应可仅含READY元数据且url为null，提交后商家详情回读获得签名URL。'
S['FileCreate']['allOf']=[{'if':{'required':['scene'],'properties':{'scene':{'const':'AFTERSALE_INSPECTION'}}},'then':{'required':['contextId']},'else':{'not':{'required':['contextId']}}}]
S['ReturnInspection']['properties']['evidenceFileIds']['uniqueItems']=True
RESPONSE_SCENARIOS={
    'unknownSettlement':{'models':['OrderSummary','OrderDetail'],'summary':'支付/退款事实未知时保留 null 与不可用原因','fields':{'actualTotal':None,'actualTotalUnavailableReason':'缺少可核验的支付分摊快照'},'itemFields':{'paidGoodsFee':None,'refundedFee':None,'refundedQuantity':None,'refundableFee':None,'refundableQuantity':None,'afterSaleUnavailableReason':'缺少可核验的成交或退款台账'}},
    'noShipment':{'models':['Logistics'],'summary':'无发货记录，不虚构承运商、运单、模式或时间','fields':{'carrierCode':None,'carrierName':None,'trackingNumber':None,'mode':None,'status':'UNAVAILABLE','events':[],'updatedAt':None,'unavailableReason':'该订单尚无已保存的发货记录'}},
    'unknownDeadline':{'models':['AftersaleEligibility'],'summary':'缺少收货完成时间时截止日未知','fields':{'deadline':None}},
    'merchantShipAction':{'models':['OrderSummary','OrderDetail'],'summary':'商家订单可由服务端返回 SHIP；消费者端不据此开放发货','fields':{'availableActions':['SHIP']},'roles':['MERCHANT'],'operations':['M-ORD-01','M-ORD-02']}
}
for model in ['ConfigWrite','Config']:
    S[model]['allOf']=[]
    for key,limits in [('site.name',{'minLength':1,'maxLength':100}),('site.logoUrl',{'format':'uri','pattern':'^https://','maxLength':2048}),('site.customerService',{'minLength':1,'maxLength':200}),('site.agreementVersion',{'pattern':r'^[A-Za-z0-9.-]{1,32}$','maxLength':32}),('site.privacyVersion',{'pattern':r'^[A-Za-z0-9.-]{1,32}$','maxLength':32})]:
        S[model]['allOf'].append({'if':{'properties':{'key':{'const':key}}},'then':{'properties':{'value':limits}}})
merchant_password=st('商家4—16位字母数字下划线，非纯数字','Example_123',lo=4,hi=16,pattern=r'^(?![0-9]+$)[A-Za-z0-9_]{4,16}$',writeOnly=True)
S['EmployeeAccountWrite']['properties']['password']=deepcopy(merchant_password)
S['Banner']['properties']['imgFileId']=ID
S['Banner']['required'].append('imgFileId')
for model in ['Activity','ActivityPublic']:
    S[model]['properties']['bannerFileId']=ID
    S[model]['required'].append('bannerFileId')
for model in ['ReviewPublic','ReviewMine']:
    S[model]['properties']['appendImages']=arr(URL,'追评图片，与主评images分开',hi=9)
    S[model]['properties']['appendCreatedAt']=nullable(TIME)
    S[model]['required']+=['appendImages','appendCreatedAt']
S['ReviewMine']['properties']['anonymous']=flag('本人提交的匿名选择',False)
S['ReviewMine']['properties']['logisticsRating']=nullable(num('未评分时为空',5,lo=1,hi=5))
S['ReviewMine']['properties']['serviceRating']=nullable(num('未评分时为空',5,lo=1,hi=5))
S['ReviewMine']['required'].append('anonymous')
S['ShopSettings']['properties']['logoUrl']=nullable(URL)
S['ShopSettings']['required'].append('logoUrl')
S['ShopApplication']['properties']['merchantUserName']=nullable(ACCOUNT)
S['ShopApplication']['properties']['merchantActivated']=flag('获批后的商家登录账号已由申请人短信激活',False)
S['ShopApplication']['required']+=['merchantUserName','merchantActivated']
obj('MerchantActivationInput',{'shopId':ID,'smsRequestId':KEY,'smsCode':CODE,'newPassword':deepcopy(merchant_password)})
obj('MerchantActivationResult',{'shopId':ID,'userName':ACCOUNT,'activated':{'type':'boolean','const':True},'sysType':{'type':'integer','const':1}})
S['SmsInput']['properties']['scene']['enum'].append('ACTIVATE_MERCHANT')

# 2026-12-10 operational contracts. Configuration publishing does not enable marketing checkout.
obj('ConsumerProductCard',{'sourceId':ID,'spuId':ID,'shopId':ID,'spuName':NAME,'priceFee':FEE,'mainImgUrl':URL,'hasStock':flag('真实可售库存')})
obj('StorefrontBannerWrite',{'title':NAME,'client':en('端别',['WEB','MINI']),'position':en('位置',['HERO','SIDE_A','SIDE_B','FLOOR']),'linkType':nullable(en('目标',['SPU','CATEGORY','URL'])),'linkValue':nullable(st('商品或分类ID；URL须HTTPS且host在服务端白名单',hi=2048)),'fileId':ID,'seq':num('排序',1,hi=9999),'startsAt':TIME,'endsAt':TIME})
extend('StorefrontBannerUpdate','StorefrontBannerWrite',{'imgId':ID,'version':VER})
extend('StorefrontBanner','StorefrontBannerWrite',{'imgId':ID,'version':VER,'status':en('配置状态',['DRAFT','PUBLISHED']),'imgUrl':URL,'spuId':nullable(ID),'linkDisabledReason':TEXT},req=['imgId','title','client','position','linkType','linkValue','fileId','seq','startsAt','endsAt','version','status','imgUrl','spuId'])
obj('StorefrontSectionWrite',{'title':NAME,'subtitle':st('副标题',lo=0,hi=200),'client':en('端别',['WEB','MINI']),'seq':num('排序',1,hi=9999),'startsAt':TIME,'endsAt':TIME,'type':en('来源互斥',['CATEGORY','SPU_LIST','KEYWORD']),'categoryId':ID,'spuIds':arr(ID,'保持人工顺序；互不重复',lo=1,hi=10),'keyword':NAME,'limit':num('最多10条',5,lo=1,hi=10)},req=['title','client','seq','startsAt','endsAt','type','limit'],d='CATEGORY需categoryId，SPU_LIST需spuIds，KEYWORD需keyword；其余两个来源字段不得携带。每店每端最多10层。')
extend('StorefrontSectionUpdate','StorefrontSectionWrite',{'sectionId':ID,'version':VER},req=S['StorefrontSectionWrite']['required']+['sectionId','version'])
extend('StorefrontSection','StorefrontSectionUpdate',{'status':en('配置状态',['DRAFT','PUBLISHED'])},req=S['StorefrontSectionUpdate']['required']+['status'])
extend('StorefrontSectionPublic','StorefrontSection',{'state':en('区分依赖失败与真实空结果',['AVAILABLE','EMPTY','UNAVAILABLE']),'products':arr(ref('ConsumerProductCard'),'权威商品投影',hi=10)},req=S['StorefrontSection']['required']+['state','products'])
obj('StorefrontHome',{'configured':flag('当前有排期内发布楼层'),'serverTime':TIME,'banners':arr(ref('StorefrontBanner'),'排期内Banner，MINI外链不开放',hi=30),'sections':arr(ref('StorefrontSectionPublic'),'最多10层',hi=10)})
obj('StorefrontSections',{'list':arr(ref('StorefrontSection'),'当前店铺配置',hi=20),'total':COUNT})
obj('StorefrontBanners',{'list':arr(ref('StorefrontBanner'),'当前店铺配置',hi=60),'total':COUNT})
obj('StorefrontDeleted',{'deleted':{'type':'boolean','const':True}})
obj('ServicePolicyWrite',{'sevenDayEnabled':flag('店铺支持七天无理由，仍需商品可退'),'invoiceRequestEnabled':flag('支持申请发票或测试凭证'),'customerServiceHours':st('客服时间',lo=0),'version':num('首次0，后续CAS',0,hi=2147483646)})
extend('ServicePolicy','ServicePolicyWrite',{'configured':flag('已有配置')})
obj('ServicePromise',{'code':NAME,'label':NAME,'icon':NAME},d='只依据真实店铺政策、商品可退标记及运费门槛投影')
S['ShopPublic']['properties']['servicePromises']=arr(ref('ServicePromise'),'无配置为空')
S['ProductDetail']['properties'].update(shopName=NAME,primaryCategoryId=nullable(ID),supportsSevenDay=nullable(flag('商品真实可退标记')))
S['FreightRule']['properties']['configured']=flag('false时defaultFee=0仅占位，报价须拒绝')
S['FreightRule']['properties']['version']=num('首次0，后续CAS',0,hi=2147483646)
obj('FreightRuleWrite',{key:deepcopy(value) for key,value in S['FreightRule']['properties'].items() if key!='configured'},
    ['defaultFee','regions','freeThresholdFee','version'],
    d='省略measurement保留原有规则，null关闭计量。未达包邮门槛时，地区或默认起步费加上按总重量或总体积向上取整的步数费用。')
obj('CartPromotionHintsInput',{'cartItemIds':arr(ID,'本人已勾选商品',lo=1,hi=100),'addressId':nullable(ID)},req=['cartItemIds'])
obj('ShopPromotionHint',{'shopId':ID,'status':en('运费可用性',['AVAILABLE','NOT_CONFIGURED','SERVICE_UNAVAILABLE','ADDRESS_REQUIRED','DIMENSIONS_REQUIRED']),'basisFee':FEE,'thresholdFee':nullable(FEE),'differenceFee':nullable(FEE),'freightFee':nullable(FEE),'ruleVersion':nullable(VER)})
obj('CartPromotionHints',{'shops':arr(ref('ShopPromotionHint'),'逐店计算；只读，不创建报价或预占')})
props={key:deepcopy(value) for key,value in S['Coupon']['properties'].items() if key not in ['couponInstanceId','claimedCount','instanceStatus','unavailableReason']}
props['version']=VER
obj('ProductCoupon',props)
extend('ProductCouponEligibility','ProductCoupon',{'claimedCount':COUNT,'canClaim':flag('尚未达到本人限额且有余量'),'reason':nullable(TEXT)})
S['ActivitySku']['properties'].pop('soldCount',None);S['ActivitySku']['properties'].pop('reservedCount',None)
S['ActivitySku']['properties'].update(soldStock=COUNT,reservedStock=COUNT)
S['ActivitySku']['required']=list(S['ActivitySku']['properties'])
for model in ['Activity','ActivityPublic']:
    S[model]['properties'].update(transactionEnabled={'type':'boolean','const':False},productsStatus=en('商品读取状态',['NOT_REQUESTED','AVAILABLE','EMPTY','UNAVAILABLE']),products=arr(ref('ConsumerProductCard'),'详情批量投影，列表不读取',hi=100),skus=arr(ref('ActivitySku'),'真实配置及预占/已售字段',lo=1,hi=100))
    S[model]['required']=list(S[model]['properties'])
S['ActivityWrite']['properties']['skus']['maxItems']=100

# Local takeover: durable wallet, per-business TEST controls, member security and R07 prices.
S['SecurityInfo']['properties']['paymentPasswordVersion']=num('支付密码修订号，未设置0',0,hi=2147483647)
S['SecurityInfo']['required'].append('paymentPasswordVersion')
S['PaymentPasswordInput']['properties']['version']=num('首次0，重置时回传安全状态修订号',0,hi=2147483646)
S['PaymentPasswordInput']['required'].append('version')
S['MemberAdmin']['properties']['memberLevelId']=ID
S['MemberAdmin']['required'].append('memberLevelId')
S['MemberLevel']['properties']['version']=VER
S['MemberLevel']['required'].append('version')
obj('MemberLevelWrite',{'name':st('等级名称','校园会员',hi=30),'status':STATUS,'reason':st('维护依据','演示会员等级',hi=200)})
extend('MemberLevelUpdate','MemberLevelWrite',{'memberLevelId':ID,'version':VER})
S['Balance']['properties'].update(availableFee=FEE,version=VER,mode=en('本地余额账本模式',['TEST']))
S['Balance']['required']=list(S['Balance']['properties'])
S['BalanceEntry']['properties'].update(type=en('真实账本动作',['RESERVE','RELEASE','PAYMENT','REFUND','TEST_CREDIT']),businessId=st('唯一账本业务号','reserve-attempt-1',hi=160),reservedAfterFee=FEE,remark=st('账本依据','支付意图预留',lo=0,hi=200))
S['BalanceEntry']['required']=list(S['BalanceEntry']['properties'])
obj('BalanceTestCredit',{'userId':ID,'amountFee':num('受控TEST入账，整数CNY分',10000,lo=1,hi=1000000000),'reason':st('测试资金依据','专用合成业务自检资金',hi=200),'version':VER})
obj('TestChannelControl',{'outcome':en('仅本笔TEST渠道结果',['PENDING','SUCCEEDED','FAILED','UNKNOWN']),'version':VER})
obj('TestPaymentState',{'attemptId':KEY,'status':PAY,'amountFee':FEE,'currency':en('币种',['CNY']),'version':VER,'mode':en('模式',['TEST'])})
extend('TestRefundState','TestPaymentState',{'refundId':st('原退款业务号','refund-1001',hi=128)},omit=['attemptId'])
obj('CommercialPrice',{'skuId':ID,'shopId':ID,'basePriceFee':FEE,'memberPriceFee':nullable(FEE),'memberLevelId':nullable(ID),'memberPriceVersion':nullable(VER),'activityId':nullable(ID),'activityVersion':nullable(VER),'activityPriceFee':nullable(FEE),'effectivePriceFee':FEE,'priceSource':en('R07本次合格最低价',['BASE','MEMBER','ACTIVITY'])})
for model in ['Activity','ActivityPublic']:
    S[model]['properties']['transactionEnabled']=flag('权威配置投影；源码默认关闭，专用环境通过必要检查后启用',False)

obj('MerchantAccountProvision',{'userName':ACCOUNT},d='审批仅指定账号名；不接受密码或启用状态。申请人短信设置独立商家密码后激活。')
S['ApplicationDecision']['properties']['merchantAccount']=ref('MerchantAccountProvision')
S['ApplicationDecision']['description']='审批按原幂等键和申请版本原子开店；merchantAccount可选，省略时生成唯一账号。账号保持禁用，申请人本人短信激活；驳回需原因且不得传账号字段。'
for field,maxlen in [('shopName',30),('contactName',20),('businessAddress',200)]:
    S['ShopApplication']['properties'][field]=st('草稿可为空；提交时按Write完整校验','',lo=0,hi=maxlen)
S['ShopApplication']['properties']['contactPhone']=st('草稿可为空；提交需有效手机号','',lo=0,hi=11,pattern=r'^(|1[3-9][0-9]{9})$')
S['ShopApplication']['properties']['categoryIds']['minItems']=0
S['ShopApplication']['properties']['qualificationFileIds']['minItems']=0
obj('QualificationRead',{'fileId':ID,'url':URL},d='已验证申请范围和平台读取权限的短时私有链接，不写入申请快照或公共店铺资料。')
S['MessageTarget']['properties']['type']['enum'].append('SHOP_APPLICATION')
S['Message']['properties']['type']['enum'].append('SHOP_APPLICATION')

# R08 exchange is a separate zero-CNY order purpose. It never requests freight cash.
S['ExchangeProduct']['properties'].update(shopId=ID,skuName=NAME,exchangeStock=COUNT,reservedStock=COUNT,soldStock=COUNT)
S['ExchangeProduct']['required']=list(S['ExchangeProduct']['properties'])
S['ExchangeOrder']['properties'].update(status=en('真实兑换处理状态',['PROCESSING','WAIT_SHIPMENT','SHIPPED','COMPLETED','CANCELLING','CANCELLED']),version=VER,orderType=en('专用订单类型',['POINT_EXCHANGE']))
S['ExchangeOrder']['properties']['freightFee']={'type':'integer','const':0,'description':'R08零现金配送'}
S['ExchangeOrder']['properties']['freightPaymentGroupId']={'type':'null','description':'不创建外部运费付款'}
S['ExchangeOrder']['required']=list(S['ExchangeOrder']['properties'])
S['ExchangeOrder']['description']='原订单履约体系中的POINT_EXCHANGE订单；积分复用原批次预占/消费/退款，现金与运费0，不叠券，不发消费奖励。CANCELLING表示原零现金售后/权益补偿尚在完成。'
for model in ['OrderSummary','OrderDetail']:
    S[model]['properties'].update(orderType=en('订单目的',['PURCHASE','POINT_EXCHANGE']),exchangePoints=nullable(COUNT))
    # Merchant/legacy projection may omit these optional fields; consumers carry the authoritative purpose.
S['ShopSettings']['properties']['contactPhone']=nullable(PHONE)
S['ShopSettings']['properties']['businessAddress']=nullable(st('经营地址；历史未配置时null','示例路1号',hi=200))
obj('ShopApplicationSummary',{'applicationId':ID,'shopName':NAME,'status':en('已提交申请状态',['SUBMITTED','APPROVED','REJECTED']),'submittedAt':nullable(TIME),'shopId':nullable(ID),'version':VER},d='工作台仅提供申请概况；不包含负责人电话、地址、资质ID或私有URL。')
S['Dashboard']['properties']['recentApplications']=arr(ref('ShopApplicationSummary'),'最近5条已提交申请；完整资料须独立入驻读取权限',hi=5)

# 2026-12-12 frozen-contract completion: explicit CAS, owner-only edit projection and security target.
S['SecurityInfo']['properties']['version']=VER
S['SecurityInfo']['required'].append('version')
S['ReviewMine']['properties'].update(canEdit=flag('主评未曾通过审核时允许本人编辑'),imageFileIds=arr(ID,'本人可编辑主评的READY文件引用',hi=9))
S['ReviewMine']['required']+=['canEdit','imageFileIds']

# List and detail return the same recipient snapshot only to the owning shop.
for base in ('OrderSummary', 'OrderDetail'):
    name = 'Merchant' + base
    model = S[name] = deepcopy(S[base])
    model['description'] = '本店订单' + ('摘要' if base == 'OrderSummary' else '详情')
    model['properties'].update(
        recipientName=nullable(st('成交地址快照中的收件人姓名，缺失时为 null', '林同学', lo=0, hi=80)),
        recipientPhone=nullable(st('成交地址快照中的收件人电话，缺失时为 null', '13800000000', lo=0, hi=20)),
    )
    model['required'] += ['recipientName', 'recipientPhone']
    RESPONSE_SCENARIOS['unknownSettlement']['models'].append(name)
RESPONSE_SCENARIOS['merchantShipAction']['models'] = ['MerchantOrderSummary', 'MerchantOrderDetail']

NOTE_VERSION = num('本店备注的版本，首次保存传 0。与订单版本分别计数', 1, hi=2147483647)
STAFF_NOTE = st('本店内部备注，空串清空，买家不可见', '随货附赠贺卡', lo=0, hi=1000)
obj('MerchantOrderNoteInput', {'version': NOTE_VERSION, 'note': STAFF_NOTE})
obj('MerchantOrderNote', {'orderId': ID, 'note': STAFF_NOTE, 'version': NOTE_VERSION,
                          'updatedAt': nullable(TIME)})
S['MerchantOrderNote']['allOf'] = [{
    'if': {'properties': {'version': {'const': 0}}},
    'then': {'properties': {'note': {'const': ''}, 'updatedAt': {'type': 'null'}}},
    'else': {'properties': {'updatedAt': TIME}},
}]
