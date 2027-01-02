"""Explicit operations; rows are the backend work checklist, not implementation claims."""
from contract_models import *
OPS=[]
def q(name,schema,required=False):return {'name':name,'in':'query','required':required,'schema':deepcopy(schema),'description':schema.get('description',name)}
PAGE=[q('pageNum',{**num('页码，从1开始',1,lo=1,hi=500),'default':1}),q('pageSize',{**num('每页数量，默认20，最大100',20,lo=1,hi=100),'default':20})]
HOT_SEARCH_PAGE=[deepcopy(PAGE[0]),q('pageSize',{**num('每页数量，默认10，最大100；兼容显式20/50等合法值',10,lo=1,hi=100),'default':10})]
CATALOG_PAGE=[q('pageNum',num('页码，从1开始，接口必填',1,lo=1,hi=500),True),q('pageSize',num('接口必填；消费者Web默认显式请求10条，兼容其他合法值',10,lo=1,hi=100),True)]
FILTERS=PAGE+[q('keyword',st('关键词，精确字段过滤优先','耳机',lo=0))]
def a(id,method,path,title,tag,req=None,res=None,roles=('CONSUMER',),p='P1',params=(),rules=(),errors=(),note='',idem=False,permission=None):
    OPS.append(dict(id=id,method=method,path=path,title=title,tag=tag,request=req,response=res,roles=list(roles),priority=p,parameters=deepcopy(list(params)),rules=list(rules),errors=list(errors),note=note,idempotency=idem,permission=permission))
def R(n):return ref(n)
PUB=('PUBLIC',);BOTH=('MERCHANT','PLATFORM');MER=('MERCHANT',);PLAT=('PLATFORM',)
a('AUTH-001','POST','/mall4cloud_auth/ua/login','三端账号密码登录','认证','LoginInput','TokenInfo',PUB,'P0',rules=('R18',),errors=('ACCOUNT_NOT_FOUND','PASSWORD_INCORRECT','ACCOUNT_LOCKED','ACCOUNT_DISABLED','CAPTCHA_REQUIRED'),note='0手机号；1商家账号；2平台账号；连续10分钟5次错密锁15分钟。')
a('AUTH-002','POST','/mall4cloud_auth/login_out','退出当前身份全部会话','认证',res=None,roles=('CONSUMER','MERCHANT','PLATFORM'),p='P0',rules=('R18',))
a('AUTH-003','POST','/mall4cloud_auth/ua/token/refresh','轮换刷新Token','认证','RefreshInput','TokenInfo',PUB,'P1',rules=('R18',),errors=('A00009',))
a('AUTH-004','POST','/mall4cloud_auth/ua/captcha/get','获取图形挑战','认证','CaptchaRequest','CaptchaChallenge',PUB,'P1',note='复用现有Anji验证码服务；适配既有CaptchaVO/ResponseModel到此投影，不混用密码字段。')
a('AUTH-005','POST','/mall4cloud_auth/ua/captcha/check','校验图形挑战','认证','CaptchaCheck','CaptchaProof',PUB,'P1',errors=('CAPTCHA_INVALID',))
a('AUTH-006','POST','/mall4cloud_auth/ua/sms','发送短信验证码','认证','SmsInput','SmsResult',PUB,'P1',rules=('R18','R20'),errors=('SMS_RATE_LIMITED','CAPTCHA_INVALID'),note='每手机号/场景60秒一次、每小时5次、每日10次；响应不含验证码；测试环境仅受控记录。')
a('AUTH-007','POST','/mall4cloud_auth/ua/sms/login','消费者短信登录','认证','SmsLoginInput','TokenInfo',PUB,'P1',rules=('R18',),errors=('SMS_CODE_INVALID','SMS_CODE_EXPIRED','ACCOUNT_LOCKED'))
a('AUTH-008','POST','/mall4cloud_user/ua/user/register','消费者手机号注册','认证','RegisterInput',None,PUB,'P1',rules=('R18',),errors=('PHONE_ALREADY_REGISTERED','SMS_CODE_INVALID'),note='沿用userName/password/nickName，短信与协议为扩展，客户端userId/tempUid不得决定身份。注册后去登录，不隐式发Token。')
a('AUTH-009','POST','/mall4cloud_auth/ua/password/reset','短信找回消费者密码','认证','ResetPasswordInput',None,PUB,'P1',rules=('R18',),errors=('SMS_CODE_INVALID','SMS_CODE_EXPIRED'))
a('AUTH-010','PUT','/mall4cloud_auth/update_password','修改当前身份密码','认证','ChangePasswordInput',roles=('CONSUMER','MERCHANT','PLATFORM'),rules=('R18',),errors=('PASSWORD_INCORRECT',))
a('AUTH-011','GET','/mall4cloud_auth/a/security','消费者安全状态','认证',res='SecurityInfo')
a('AUTH-012','PUT','/mall4cloud_auth/a/payment-password','设置或重设余额支付密码','认证','PaymentPasswordInput',rules=('R18',),errors=('SMS_CODE_INVALID',))
a('AUTH-013','POST','/mall4cloud_auth/ua/wechat/login','微信小程序登录','认证','WechatLoginInput','TokenInfo',PUB,'P2',rules=('R18',),errors=('WECHAT_CODE_INVALID','PHONE_BIND_REQUIRED'),note='仅提交wx.login code；openid/unionid服务端查证。未绑定时403 PHONE_BIND_REQUIRED，details.recoveryId返回5分钟一次性bindTicket，再调用AUTH-014；不对客户端泄露AppSecret。')
a('AUTH-014','POST','/mall4cloud_auth/ua/wechat/bind-phone','微信首次绑定已验证手机号','认证','WechatBindInput','TokenInfo',PUB,'P2',rules=('R18',),errors=('WECHAT_CODE_INVALID','SMS_CODE_INVALID','RESOURCE_CONFLICT'),idem=True,note='绑定票据缓存服务端openid，短信scene=BIND_WECHAT；已有手机号绑定既有消费者，未注册引导AUTH-008先注册，不重复创建身份。')
a('AUTH-015','PUT','/mall4cloud_auth/a/phone','验证新旧手机号后换绑','认证','PhoneChangeInput','SecurityInfo',p='P1',rules=('R18',),errors=('SMS_CODE_INVALID','PHONE_ALREADY_REGISTERED'),note='分别验证Token当前手机号和newPhone的CHANGE_PHONE验证码；成功失效全部消费者会话并通知旧手机/站内记录。')
a('AUTH-016','POST','/mall4cloud_auth/a/merchant-activation','申请人短信激活获批商家账号','认证','MerchantActivationInput','MerchantActivationResult',p='P1',rules=('R14','R18'),errors=('SMS_CODE_INVALID','APPLICATION_STATE_CONFLICT'),idem=True,note='消费者Token必须为已APPROVED申请的原申请人；短信绑定当前本人phone及ACTIVATE_MERCHANT场景。审批预建的商家账号在首次激活前不能登录，申请人设独立商家密码后启用；只返回userName，不返回任何密码，之后sysType=1登录。重复同键恢复成功，已激活换键拒绝；商家后续改密走AUTH-010。')
a('FILE-001','POST','/mall4cloud_biz/a/files/upload-ticket','申请上传凭证','文件','FileCreate','UploadTicket',('CONSUMER','MERCHANT','PLATFORM'),'P1',errors=('FILE_TYPE_INVALID','FILE_TOO_LARGE','AFTERSALE_STATE_CONFLICT'),note='JWT绑定上传者/用途，签名有效5分钟；AFTERSALE_INSPECTION仅商家，contextId绑定当前店铺RETURNING售后，其他用途不得携带contextId；保留原oss接口给上游客户端，本项目新组件统一fileId流程。')
a('FILE-002','POST','/mall4cloud_biz/a/files/{fileId}/complete','提交上传完成并校验文件','文件','FileComplete','FileInfo',('CONSUMER','MERCHANT','PLATFORM'),'P1',errors=('FILE_NOT_READY','FILE_HASH_MISMATCH'),idem=True)
a('FILE-003','GET','/mall4cloud_biz/a/files/{fileId}','查询本人的文件处理结果','文件',res='FileInfo',roles=('CONSUMER','MERCHANT','PLATFORM'),note='资质/售后凭证只授权本人、本店处理人员或平台审核员；返回短时签名URL。')
a('FILE-004','DELETE','/mall4cloud_biz/a/files/{fileId}','删除未关联的本人文件','文件',roles=('CONSUMER','MERCHANT','PLATFORM'),errors=('RESOURCE_IN_USE',),note='已关联订单证据不可物理删除；仅清理未引用文件。')
a('CAT-001','GET','/mall4cloud_search/ua/search/simple_page','搜索商品和三级分类后代','商品浏览',res=dict(type='object',properties={'list':arr(R('SearchGroup'),'兼容分组'),'total':COUNT,'pages':COUNT,'pageNum':COUNT,'pageSize':COUNT},required=['list','total','pages','pageNum','pageSize'],additionalProperties=False),roles=PUB,p='P0',params=CATALOG_PAGE+[q('keyword',st('商品关键词','耳机',lo=0)),q('sort',num('1最新2销量倒序3销量正序4价格倒序5价格正序',1,lo=1,hi=5)),q('primaryCategoryId',ID),q('secondaryCategoryId',ID),q('categoryId',ID),q('shopId',ID),q('minPrice',FEE),q('maxPrice',FEE),q('hasStock',num('1仅有货',1,enum=[1])),q('brandName',st('品牌完整名称','Morrow',hi=80)),q('color',st('颜色规格完整值','蓝色',hi=80)),q('originPlace',st('商品产地','陕西',hi=80)),q('launchedFrom',DATE),q('launchedTo',DATE)],rules=('R15',),errors=('CATEGORY_DISABLED','VALIDATION_FAILED'),note='多个分类条件需属于同一祖先链，否则422。价格和上市日期含边界，商品须同时满足所有选中的条件。')
a('CAT-002','GET','/mall4cloud_product/ua/category/shop_category_list','读取平台/店铺分类树','商品浏览',res=arr(R('Category'),'分类树',hi=500),roles=PUB,p='P0',params=[q('shopId',ROOT,True)],rules=('R15',))
a('CAT-003','GET','/mall4cloud_multishop/ua/app/hot_search/list','有效热搜词','商品浏览',res=arr(R('HotSearch'),'启用且本范围热搜'),roles=PUB,p='P0',params=[q('shopId',ROOT,True)])
a('CAT-004','GET','/mall4cloud_multishop/ua/index_img/list','有效排期轮播','商品浏览',res=arr(R('Banner'),'有效轮播',hi=9),roles=PUB,p='P0',params=[q('shopId',ROOT,True)],rules=('R20',))
a('CAT-005','GET','/mall4cloud_product/ua/spu/prod_info','商品详情与可售原因','商品浏览',res='ProductDetail',roles=PUB,p='P0',params=[q('spuId',ID,True)],rules=('R03','R07','R15'),errors=('PRODUCT_UNAVAILABLE',))
a('CAT-006','GET','/mall4cloud_multishop/ua/shop_detail/head_info','店铺公开首页资料','商品浏览',res='ShopPublic',roles=PUB,params=[q('shopId',ID,True)],rules=('R14',))
a('CAT-007','GET','/mall4cloud_multishop/ua/shops/page','搜索店铺','商品浏览',res=('page','ShopPublic'),roles=PUB,params=PAGE+[q('keyword',NAME)])
a('CAT-008','GET','/mall4cloud_product/ua/spu/{spuId}/reviews','商品公开评价分页','评价',res=('page','ReviewPublic'),roles=PUB,params=PAGE+[q('sort',en('排序',['LATEST','RATING_DESC','RATING_ASC'])),q('hasImages',flag('仅带图')),q('ratingGroup',en('好评4–5星、中评3星、差评1–2星',['POSITIVE','NEUTRAL','NEGATIVE']))],rules=('R13',),note='公开评价按评分与图片条件组合筛选，分页总数使用相同条件。仅返回已审核评价，匿名用户脱敏。')
a('CAT-009','GET','/mall4cloud_product/ua/brand/page','可筛选品牌分页','商品浏览',res=('page','Brand'),roles=PUB,params=PAGE+[q('categoryId',ID)])
a('CART-001','GET','/mall4cloud_product/a/shop_cart/info','读取分店购物车','购物车',res='Cart',p='P0',rules=('R03','R15'),note='availableStock是可售数，失效项保留给用户清理；totalMoney仅选中且有效项，不作为交易报价。')
a('CART-002','POST','/mall4cloud_product/a/shop_cart/change_item','加购或数量增量修改','购物车','CartChange',p='P0',rules=('R03','R15'),errors=('OUT_OF_STOCK','PRODUCT_UNAVAILABLE','QUANTITY_INVALID'),note='新增count必须>0；已有项允许负增量但最终>=1。明确0/小数/超量拒绝，禁止跨用户cartItemId、SKU/SPU错配。该增量接口客户端丢响应先重读购物车，不盲目重复增量。')
a('CART-003','POST','/mall4cloud_product/a/shop_cart/check_items','批量设置购物项勾选','购物车',arr(R('CartCheck'),'显式目标勾选',lo=1),p='P0',note='全批校验归属；任一非法整批拒绝。设置同一值不累计。')
a('CART-004','DELETE','/mall4cloud_product/a/shop_cart/delete_item','批量删除本人购物项','购物车',arr(ID,'JSON数组，保留旧调用',lo=1),p='P0',note='不存在的本人项幂等成功；不能通过跨用户ID探测记录。')
a('ADDR-001','GET','/mall4cloud_user/user_addr/list','读取本人地址列表','地址',res=arr(R('Address'),'最多10条',hi=10),p='P0',rules=('R16',))
a('ADDR-002','GET','/mall4cloud_user/user_addr','读取单个本人地址','地址',res='Address',params=[q('addrId',ID,True)])
a('ADDR-003','POST','/mall4cloud_user/user_addr','新增本人地址','地址','AddressWrite','Address',p='P0',rules=('R16',),errors=('ADDRESS_LIMIT','REGION_INVALID'),note='最多10条。第一条自动默认，设为默认时事务取消原默认，名称需与地区ID一致。')
a('ADDR-004','PUT','/mall4cloud_user/user_addr','更新本人地址/切换默认','地址','AddressUpdate','Address',p='P0',rules=('R16',),errors=('VERSION_CONFLICT','REGION_INVALID','DEFAULT_ADDRESS_REQUIRED'),note='保留默认地址不能直接改普通的现有行为，改设另一地址为默认。')
a('ADDR-005','DELETE','/mall4cloud_user/user_addr','删除非默认本人地址','地址',params=[q('addrId',ID,True),q('version',VER,True)],errors=('DEFAULT_ADDRESS_REQUIRED','VERSION_CONFLICT'),note='保留上游默认地址不可删规则，先设其他默认；仅剩唯一默认时仍拒绝删除。')
a('ADDR-006','GET','/mall4cloud_user/area/list_by_pid','逐级地区列表','地址',res=arr(R('Area'),'省市区',hi=500),roles=PUB,params=[q('pid',ROOT,True)])
a('MEM-001','GET','/mall4cloud_user/a/member/summary','会员中心最小汇总','会员',res='AccountSummary')
a('MEM-002','GET','/mall4cloud_user/a/user/simple_info','本人资料','会员',res='Profile',note='旧nickName/img/birthDate等字段通过兼容映射保留；本契约nickname/avatarUrl为项目规范字段。')
a('MEM-003','POST','/mall4cloud_user/a/user','修改本人资料','会员','ProfileUpdate','Profile',errors=('VERSION_CONFLICT','FILE_NOT_READY'),note='手机号不能通过资料接口修改，未知userId/shopId拒绝。')
a('MEM-004','GET','/mall4cloud_user/a/points/account','积分余额/签到/到期信息','积分',res='PointsAccount',rules=('R08','R09','R20'))
a('MEM-005','GET','/mall4cloud_user/a/points/ledger','积分明细分页','积分',res=('page','PointsEntry'),params=PAGE+[q('type',S['PointsEntry']['properties']['type'])],rules=('R08','R09'))
a('MEM-006','POST','/mall4cloud_user/a/points/sign-in','北京时间每日签到','积分',res='SignResult',rules=('R08','R20'),idem=True,note='同用户同北京时间日期唯一；重复返回alreadySigned=true/rewardPoints=0；并发仅记一次账。')
a('MEM-007','GET','/mall4cloud_product/a/favorites/page','收藏商品分页','收藏',res=('page','ProductCard'),params=PAGE,note='包含下架商品并标saleStatus/unavailableReason，不能悄悄丢失收藏记录。')
a('MEM-008','PUT','/mall4cloud_product/a/favorites','设置收藏目标状态','收藏','FavoriteSet','FavoriteResult',note='selected是目标布尔状态，不使用翻转；重复调用无副作用。')
a('MEM-009','GET','/mall4cloud_product/a/favorites/{spuId}','查询一个商品收藏状态','收藏',res='FavoriteResult')
a('MEM-010','GET','/mall4cloud_user/a/messages/page','本人消息分页','消息',res='MessagePage',params=PAGE+[q('unreadOnly',flag('只未读'))],rules=('R20',))
a('MEM-011','PUT','/mall4cloud_user/a/messages/read','批量/全部标记已读','消息','ReadMessages',rules=('R20',))
a('MSG-001','GET','/mall4cloud_user/a/messages/unread-count','本人可见消息未读数','消息',res='MessageUnreadCount',rules=('R20',))
a('MEM-012','GET','/mall4cloud_payment/a/balance','余额账户状态','余额',res='Balance',rules=('R04','R05'))
a('MEM-013','GET','/mall4cloud_payment/a/balance/ledger','余额流水','余额',res=('page','BalanceEntry'),params=PAGE)
a('PROMO-001','GET','/mall4cloud_multishop/ua/coupons/page','公开领券中心','营销',res=('page','CouponPublic'),roles=PUB,params=PAGE+[q('shopId',ID)],rules=('R06','R20'))
a('PROMO-002','GET','/mall4cloud_user/a/coupons/page','本人的券实例分页','营销',res=('page','CouponMine'),params=PAGE+[q('instanceStatus',S['Coupon']['properties']['instanceStatus'])],rules=('R06',),note='个人券必须有couponInstanceId/instanceStatus，公开模板不返回他人的券实例。')
a('PROMO-003','POST','/mall4cloud_user/a/coupons/{couponId}/claim','领取优惠券','营销',res='CouponMine',rules=('R06','R20'),errors=('COUPON_SOLD_OUT','COUPON_CLAIM_LIMIT','ACTIVITY_NOT_ACTIVE'),idem=True)
a('PROMO-004','GET','/mall4cloud_multishop/ua/activities/page','活动列表','营销',res=('page','ActivityPublic'),roles=PUB,params=PAGE+[q('shopId',ID)],rules=('R07','R19','R20'))
a('PROMO-005','GET','/mall4cloud_multishop/ua/activities/{activityId}','活动详情及SKU资格规则','营销',res='ActivityPublic',roles=PUB,rules=('R07','R19','R20'))
a('PROMO-006','GET','/mall4cloud_product/ua/exchanges/page','积分兑换商品列表','积分兑换',res=('page','ExchangeProduct'),roles=PUB,params=PAGE,rules=('R08',))
a('PROMO-007','POST','/mall4cloud_order/a/exchange-orders','创建专用积分兑换订单','积分兑换','ExchangeOrderInput','ExchangeOrder',rules=('R03','R08','R09'),errors=('POINTS_INSUFFICIENT','OUT_OF_STOCK','PURCHASE_LIMIT'),idem=True,note='不叠券/现金折扣、不发消费积分；商品仅积分，运费若非0单独支付，失败/取消按原批次返还。')
a('PROMO-008','GET','/mall4cloud_order/a/exchange-orders/page','本人积分兑换订单','积分兑换',res=('page','ExchangeOrder'),params=PAGE)
a('PROMO-009','POST','/mall4cloud_order/a/exchange-orders/{exchangeOrderId}/cancel','取消未履约积分兑换订单','积分兑换','CancelInput','ExchangeOrder',rules=('R03','R08','R09','R10'),idem=True)
a('TRD-001','POST','/mall4cloud_order/a/checkout/quote','生成5分钟报价/提交令牌','交易','QuoteInput','Quote',p='P0',rules=('R01','R02','R05','R06','R07','R08','R16','R17','R19'),errors=('OUT_OF_STOCK','PRODUCT_UNAVAILABLE','ADDRESS_REQUIRED','COUPON_UNAVAILABLE','POINTS_INSUFFICIENT','PURCHASE_LIMIT'),note='quoteId绑定本人和完整输入，兼作一次性提交令牌；仅报价不建正式订单、不预占。每店至多一张店铺券，组至多一张平台券；先活动/会员低价→店券→平台券→积分。')
a('TRD-002','POST','/mall4cloud_order/a/checkout/submit','幂等拆单提交/丢响应恢复','交易','SubmitInput','TradeCreated',p='P0',rules=('R01','R02','R03','R04','R06','R08'),errors=('QUOTE_EXPIRED','PRICE_CHANGED','OUT_OF_STOCK','IDEMPOTENCY_CONFLICT'),idem=True,note='先查幂等成功结果再校验报价过期；重新校验/计价；任一子单失败全组不成立；原子预占库存/券/积分，返回同一tradeId和paymentGroupId。')
a('TRD-003','GET','/mall4cloud_order/a/checkout/quotes/{quoteId}','查询本人报价与提交恢复状态','交易',res='QuoteRecovery',p='P0',rules=('R01','R02'),note='只读恢复。报价已提交仍保留trade引用，不把已创建订单当QUOTE_EXPIRED。')
a('TRD-004','POST','/mall4cloud_order/a/checkout/requote','关组确认后为剩余未付子单重报价','交易','RequoteInput','Quote',p='P0',rules=('R01','R02','R03','R04','R06','R16'),errors=('PAYMENT_IN_PROGRESS','ORDER_ALREADY_PAID','ORDER_STATE_CONFLICT','OUT_OF_STOCK','COUPON_UNAVAILABLE'),note='必须旧组已确认关闭且未扣款；orderIds恰好为原trade全部剩余有效未付子单。返回replacementOf=旧组ID；expiresAt=min(当前+5分钟,原支付截止)。用户确认后TRD-002提交同quote，不重复建订单/库存预占，原子更新剩余子单金额快照、替换组及券积分差额预占；tradeId/orderId不变，截止不延长。')
obj('BuyNowQuoteInput',{'skuId':ID,'count':num('立即购买数量',1,lo=1,hi=999),**{k:v for k,v in S['QuoteInput']['properties'].items() if k!='cartItemIds'}},['skuId','count','addressId'])
a('TRD-005','POST','/mall4cloud_order/a/checkout/buy-now/quote','立即购买权威报价','交易','BuyNowQuoteInput','Quote',p='P0',rules=('R01','R02','R03','R06','R07','R08','R16'),errors=('OUT_OF_STOCK','COUPON_UNAVAILABLE'),note='与购物车共用价格、资格、运费及权益算法；提交仍走TRD-002。')
obj('QuoteRecovery',{'quote':nullable(R('Quote')),'status':en('报价状态',['VALID','EXPIRED','SUBMITTING','SUBMITTED','REJECTED']),'trade':nullable(R('TradeCreated'))})
a('PAY-001','GET','/mall4cloud_payment/a/payment/groups/{paymentGroupId}','查询支付组和可用渠道','支付',res='PaymentGroup',p='P0',rules=('R02','R04','R05'))
a('PAY-002','POST','/mall4cloud_payment/a/payment/groups/{paymentGroupId}/attempts','创建/恢复支付尝试','支付','PaymentAttemptInput','PaymentAttempt',p='P0',rules=('R02','R04','R05','R18'),errors=('PAYMENT_CHANNEL_UNAVAILABLE','PAYMENT_IN_PROGRESS','BALANCE_INSUFFICIENT','PAYMENT_PASSWORD_INVALID','IDEMPOTENCY_CONFLICT'),idem=True,note='PENDING/PROCESSING/UNKNOWN旧尝试禁止并行新渠道；FAILED后才允许新键新尝试。余额必填支付密码，其他渠道禁止。')
a('PAY-003','GET','/mall4cloud_payment/a/payment/attempts/{attemptId}','查询支付尝试/恢复QR','支付',res='PaymentAttempt',p='P0',rules=('R04',),note='5秒轮询，UNKNOWN不得当成功/失败；未完成返回仍有效action，刷新可恢复。')
a('PAY-004','POST','/mall4cloud_payment/a/payment/groups/{paymentGroupId}/close','关闭旧组并查证全部尝试','支付','CloseGroupInput','CloseGroupResult',p='P0',rules=('R02','R04','R16'),errors=('PAYMENT_IN_PROGRESS','ORDER_ALREADY_PAID'),idem=True,note='先冻结新尝试，逐渠道查/关单；UNKNOWN时canRequote=false；已付禁止重建未付组。')
a('ORD-001','GET','/mall4cloud_order/p/myOrder/search_order','本人订单列表','订单',res=('page','OrderSummary'),p='P0',params=PAGE+[q('status',ORDER),q('spuName',st('商品名关键字','耳机',lo=0))],rules=('R02','R10'))
a('ORD-002','GET','/mall4cloud_order/p/myOrder/order_detail','本人订单详情/权威允许动作','订单',res='OrderDetail',p='P0',params=[q('orderId',ID,True)],rules=('R02','R05','R10','R16','R17'),note='actualTotal 无权威支付分摊时为null并带actualTotalUnavailableReason；订单行成交/退款/可退金额与数量没有对应快照时为null并带afterSaleUnavailableReason。不得用商品标价或0代替未知。动作仍由服务端按身份与状态生成。')
a('ORD-003','GET','/mall4cloud_order/p/myOrder/order_count','本人各状态订单计数','订单',res='OrderCounts',p='P0')
a('ORD-004','PUT','/mall4cloud_order/p/myOrder/cancel/{orderId}','取消未付款子单','订单','CancelInput','CancelResult',p='P0',rules=('R02','R03','R04','R10'),errors=('ORDER_STATE_CONFLICT','PAYMENT_IN_PROGRESS','ORDER_ALREADY_PAID'),idem=True,note='扩展现有前端无body调用：临时兼容无version时在服务器做状态条件更新；新客户端必须带version/reason。多店取消后须先关旧组，再用户确认剩余报价；截止不延长。')
a('ORD-005','PUT','/mall4cloud_order/p/myOrder/receipt/{orderId}','本人确认收货','订单','VersionInput','OrderDetail',p='P0',rules=('R10','R11','R13'),errors=('ORDER_STATE_CONFLICT',),note='只待收货可确认，记录receivedAt为七天/评价资格依据；兼容旧无body调用，服务端仍条件更新。')
a('ORD-006','DELETE','/mall4cloud_order/p/myOrder/{orderId}','隐藏本人已结束订单记录','订单',params=[q('version',VER)],note='网页传当前版本，兼容旧客户端省略版本。完成或关闭且无进行中售后时隐藏本人记录。重复请求只更新一次，交易账本与商家历史继续保留。',errors=('ORDER_STATE_CONFLICT','VERSION_CONFLICT'))
a('ORD-007','POST','/mall4cloud_order/a/orders/{orderId}/cancel-paid','已付未发货取消退款','订单','CancelInput','CancelResult',p='P0',rules=('R03','R09','R10'),errors=('ORDER_STATE_CONFLICT',),idem=True,note='锁履约后禁止商家发货，原路退款成功关闭并回补已扣在库；不要求买家寄回。')
a('ORD-008','PUT','/mall4cloud_order/a/orders/{orderId}/address','申请修改订单地址','订单','AddressChange','OrderDetail',rules=('R02','R16'),errors=('ADDRESS_CHANGE_REQUIRES_REQUOTE','ORDER_STATE_CONFLICT'),note='未付款走关组→重新报价确认，不静默改旧组；已付仅未发货且不改变已付金额时可更新快照。')
a('ORD-009','GET','/mall4cloud_order/a/orders/{orderId}/logistics','本人订单物流','物流',res='Logistics',rules=('R12','R20'),note='无已保存发货记录或记录不完整时status=UNAVAILABLE，承运商/运单/模式/updatedAt均null，events=[]并返回原因。当前无实时承运商轨迹；不得伪造事件或更新时间。')
a('ORD-010','GET','/mall4cloud_order/ua/logistics/carriers','有效承运商与单号提示规则','物流',res=arr(R('Carrier'),'承运商'),roles=PUB,rules=('R12',))
a('ORD-011','GET','/mall4cloud_order/a/orders/{orderId}/aftersale-eligibility','售后逐明细可退资格','售后',res='AftersaleEligibility',p='P0',rules=('R09','R11','R12','R17'),note='deadline 在服务端无收货完成时间时为null；不能用当前时间或下单时间推导七天窗口。')
a('ORD-012','GET','/mall4cloud_order/a/orders/{orderId}/invoice','订单发票申请/测试电子凭证','订单',res='InvoiceRecord',rules=('R17',))
obj('InvoiceRecord',{'invoice':R('Invoice'),'status':en('处理状态',['NOT_REQUESTED','REQUESTED','PROCESSING','COMPLETED','REJECTED']),'documentUrl':nullable(URL),'isTest':flag('课设凭证必须true'),'reason':nullable(TEXT)})
a('AFTER-001','POST','/mall4cloud_order/a/aftersales','申请部分/全额售后','售后','AftersaleApply','Aftersale',p='P0',rules=('R05','R09','R11','R12','R17'),errors=('AFTERSALE_INELIGIBLE','REFUND_EXCEEDS_PAID','REFUND_QUANTITY_EXCEEDED','FILE_NOT_READY'),idem=True)
a('AFTER-002','GET','/mall4cloud_order/a/aftersales/page','本人售后分页','售后',res=('page','Aftersale'),params=PAGE+[q('status',AFTER)])
a('AFTER-003','GET','/mall4cloud_order/a/aftersales/{aftersaleId}','本人售后详情/进度','售后',res='Aftersale',p='P0',rules=('R11',))
a('AFTER-004','POST','/mall4cloud_order/a/aftersales/{aftersaleId}/cancel','撤销未退款售后','售后','ReasonInput','Aftersale',rules=('R09','R11'),errors=('ORDER_STATE_CONFLICT',),idem=True)
a('AFTER-005','POST','/mall4cloud_order/a/aftersales/{aftersaleId}/return','提交自行寄回运单','售后','ReturnSubmit','Aftersale',rules=('R12',),errors=('TRACKING_INVALID','ORDER_STATE_CONFLICT'),idem=True)
a('AFTER-006','GET','/mall4cloud_order/a/aftersales/{aftersaleId}/pickup-slots','可预约取件时段','售后',res=arr(R('PickupSlot'),'可预约时间'),rules=('R12',))
a('AFTER-007','POST','/mall4cloud_order/a/aftersales/{aftersaleId}/pickup','预约测试取件','售后','PickupInput','PickupResult',rules=('R12',),errors=('PICKUP_UNAVAILABLE','ADDRESS_REQUIRED','AFTERSALE_STATE_CONFLICT'),idem=True,note='仅本人WAIT_RETURN退货退款；地址归属、version CAS、时段容量、唯一预约与同键同体。返回PickupResult，不是Aftersale。预约进入RETURNING，TEST回放不执行收货验货/退款/回库。')
a('PICKUP-001','GET','/mall4cloud_order/a/aftersales/{aftersaleId}/pickup','查询本人TEST预约与轨迹，恢复未知结果','售后',res=nullable(R('PickupResult')),rules=('R12','R20'),note='无预约返回null，不视为在途POST失败；已存在结果携带本人原requestKey，调用方仅在与本地意图相符时完成恢复。')
a('AFTER-008','POST','/mall4cloud_order/a/aftersales/{aftersaleId}/platform-review','申请平台介入','售后','ReasonInput','Aftersale',rules=('R11',),idem=True)
a('AFTER-009','GET','/mall4cloud_payment/a/refunds/{refundId}','本人退款渠道结果','售后',res='Refund',p='P0',rules=('R04','R09','R11'),note='UNKNOWN只查询/查证，不能用新退款单重复退钱。')
a('REV-001','POST','/mall4cloud_product/a/reviews','提交订单明细主评价','评价','ReviewCreate','ReviewMine',rules=('R08','R13'),errors=('REVIEW_NOT_ALLOWED','REVIEW_ALREADY_EXISTS','FILE_NOT_READY'),idem=True)
a('REV-002','GET','/mall4cloud_product/a/reviews/page','本人评价含待审/驳回','评价',res=('page','ReviewMine'),params=PAGE+[q('status',S['ReviewMine']['properties']['status'])],rules=('R13',))
a('REV-003','POST','/mall4cloud_product/a/reviews/{reviewId}/append','一次追评','评价','ReviewAppend','ReviewMine',rules=('R13',),errors=('APPEND_REVIEW_EXPIRED','REVIEW_ALREADY_APPENDED'),idem=True)
a('REV-004','PUT','/mall4cloud_product/a/reviews/{reviewId}/like','设置点赞目标状态','评价','LikeInput','ReviewPublic',rules=('R13',))
obj('LikeInput',{'selected':flag('显式点赞目标状态')})
a('REV-005','POST','/mall4cloud_product/a/reviews/{reviewId}/reports','举报评价','评价','ReviewReport','Created',rules=('R13',),idem=True)
a('REV-006','PUT','/mall4cloud_product/a/reviews/{reviewId}','编辑本人未公开/被驳回评价并重审','评价','ReviewEdit','ReviewMine',rules=('R13',),errors=('REVIEW_NOT_ALLOWED',),note='仅PENDING/REJECTED；已经公开内容不直接覆盖，变更保留审核历史。')
a('REV-007','DELETE','/mall4cloud_product/a/reviews/{reviewId}','本人删除评价','评价','ReviewDelete','ReviewDeleted',rules=('R13',),errors=('NOT_FOUND','VERSION_CONFLICT','VALIDATION_FAILED'),note='只按Token用户及version删除；同一删除重放成功但不再增加版本/历史。公开列表和评分统计排除逻辑删除记录，订单行唯一事实与积分账本保留。')
a('REV-008','POST','/mall4cloud_product/a/reviews/content-check','评价草稿内容提示','评价','ReviewContentCheck','ReviewContentChecked',rules=('R13',),errors=('VALIDATION_FAILED',),note='登录消费者在输入时查询是否命中审核规则。提交评价时重新校验并进入审核。')
obj('ReviewEdit',{'content':S['ReviewCreate']['properties']['content'],'imageFileIds':arr(ID,'图片',hi=9),'version':VER})
a('SHOP-001','GET','/mall4cloud_multishop/a/shop-application','读取本人申请或空','入驻',res=nullable(R('ShopApplication')),rules=('R14',))
a('SHOP-002','PUT','/mall4cloud_multishop/a/shop-application/draft','保存入驻草稿','入驻','ApplicationDraft','ShopApplication',rules=('R14',),note='草稿允许未填写字段；首次version=0，之后返回版本。')
obj('ApplicationDraft',{**S['ShopApplicationWrite']['properties'],'version':num('首次0，其后当前版本',0,hi=2147483647)},['version'])
a('SHOP-003','POST','/mall4cloud_multishop/a/shop-application/submit','提交/驳回后重提入驻资料','入驻','ShopApplicationWrite','ShopApplication',rules=('R14',),errors=('FILE_NOT_READY','SHOP_NAME_EXISTS','APPLICATION_STATE_CONFLICT'),idem=True)
a('SHOP-004','GET','/mall4cloud_multishop/ua/shop_detail/check_shop_name','店名可用性提示','入驻',res='NameAvailability',roles=PUB,params=[q('shopName',st('店名','校园数码店',lo=2,hi=30),True)],note='可用性提示不能代替提交时数据库唯一约束。')
obj('NameAvailability',{'available':flag('是否可用'),'reason':nullable(TEXT)})

def crud(prefix,base,title,tag,read,write,idfield,roles=BOTH,rules=(),page=True,delete=True,detail=True):
    """Legacy query-ID routes are retained; payload/response extensions are explicit."""
    props=S[read]['properties']
    params=FILTERS+([q('status',props['status'])] if 'status' in props else [])
    if page:a(prefix+'-01','GET',base+'/page',title+'分页',tag,res=('page',read),roles=roles,p='P2',params=params,rules=rules,permission=prefix.lower()+':read')
    if detail:a(prefix+'-02','GET',base,title+'详情',tag,res=read,roles=roles,p='P2',params=[q(idfield,ID,True)],rules=rules,permission=prefix.lower()+':read')
    a(prefix+'-03','POST',base,'新增'+title,tag,write,read,roles,'P2',rules=rules,errors=('RESOURCE_CONFLICT',),permission=prefix.lower()+':write')
    update=prefix.replace('-','')+'Update'
    extend(update,write,{idfield:ID,'version':VER})
    a(prefix+'-04','PUT',base,'修改'+title,tag,update,read,roles,'P2',rules=rules,errors=('VERSION_CONFLICT','RESOURCE_IN_USE'),permission=prefix.lower()+':write')
    if delete:a(prefix+'-05','DELETE',base,'删除'+title,tag,roles=roles,p='P2',params=[q(idfield,ID,True),q('version',VER,True)],rules=rules,errors=('RESOURCE_IN_USE','LAST_ADMIN_PROTECTED'),permission=prefix.lower()+':delete',note='仅无引用/允许删除的记录；业务流水不可删，删除采用软删并记审计。')

a('M-DASH-01','GET','/mall4cloud_multishop/m/dashboard','本店待办与最近订单','商家工作台',res='Dashboard',roles=MER,p='P2',permission='dashboard:read')
a('P-DASH-01','GET','/mall4cloud_platform/p/dashboard','平台待办与最近入驻','平台工作台',res='Dashboard',roles=PLAT,p='P2',permission='dashboard:read')
a('M-PROD-01','GET','/mall4cloud_product/admin/spu/page','本店商品分页','商家商品',res=('page','ProductAdmin'),roles=MER,p='P2',params=FILTERS+[q('reviewStatus',S['ProductAdmin']['properties']['reviewStatus']),q('saleStatus',SALE),q('categoryId',ID)],rules=('R15',),permission='product:read')
a('P-PROD-01','GET','/mall4cloud_product/admin/spu/platform_page','平台跨店商品分页','平台商品',res=('page','ProductAdmin'),roles=PLAT,p='P2',params=FILTERS+[q('shopId',ID),q('reviewStatus',S['ProductAdmin']['properties']['reviewStatus']),q('saleStatus',SALE)],rules=('R15',),permission='product:read')
a('ADM-PROD-02','GET','/mall4cloud_product/admin/spu','商品完整资料/SKU/库存','商家商品',res='ProductAdmin',roles=BOTH,p='P2',params=[q('spuId',ID,True)],rules=('R03','R15'),permission='product:read')
a('M-PROD-03','POST','/mall4cloud_product/admin/spu','保存本店商品草稿','商家商品','ProductWrite','ProductAdmin',MER,'P2',rules=('R03','R07','R15'),errors=('SKU_COMBINATION_DUPLICATED','FILE_NOT_READY'),permission='product:write',note='后台shopId从Token，不信任用户传店铺；旧imgUrls/skuList.priceFee适配保留，新增fileId需要解析后持久化；品牌可空。')
a('M-PROD-04','PUT','/mall4cloud_product/admin/spu','编辑本店商品并重置必要审核','商家商品','ProductUpdate','ProductAdmin',MER,'P2',rules=('R03','R07','R15'),errors=('VERSION_CONFLICT','SKU_COMBINATION_DUPLICATED'),permission='product:write',note='不得通过总库存或initialStock覆盖有效预占；审核中不可同时修改；影响售卖的资料变更需重审，旧交易快照不变。')
a('M-PROD-05','DELETE','/mall4cloud_product/admin/spu','软删本店可删除商品','商家商品',roles=MER,p='P2',params=[q('spuId',ID,True),q('version',VER,True)],rules=('R15',),errors=('RESOURCE_IN_USE',),permission='product:delete')
a('M-PROD-06','PUT','/mall4cloud_product/admin/spu/prod_status','本店上下架','商家商品','ProductStatusInput','ProductAdmin',MER,'P2',rules=('R15',),errors=('PRODUCT_REVIEW_REQUIRED','SHOP_CLOSED','CATEGORY_DISABLED'),permission='product:publish')
a('M-PROD-07','POST','/mall4cloud_product/m/spu/{spuId}/submit-review','本店提交/重提审核','商家商品','VersionInput','ProductAdmin',MER,'P2',rules=('R15',),permission='product:publish')
a('P-PROD-08','GET','/mall4cloud_product/p/spu/reviews/page','平台待审核商品队列','平台商品审核',res=('page','ProductAdmin'),roles=PLAT,p='P2',params=FILTERS+[q('reviewStatus',S['ProductAdmin']['properties']['reviewStatus']),q('shopId',ID)],rules=('R15',),permission='product:review')
a('P-PROD-09','POST','/mall4cloud_product/p/spu/{spuId}/review','平台审核商品','平台商品审核','ReviewDecision','ProductAdmin',PLAT,'P2',rules=('R15',),errors=('VERSION_CONFLICT',),idem=True,permission='product:review')
a('P-PROD-10','POST','/mall4cloud_product/p/spu/{spuId}/offline','平台违规下架','平台商品审核','ReasonInput','ProductAdmin',PLAT,'P2',rules=('R15',),idem=True,permission='product:offline',note='理由必填，必须重审才可再次上架；同步缓存和搜索不可售状态。')
crud('ADM-CAT','/mall4cloud_product/admin/category','平台/店铺分类','分类','Category','CategoryWrite','categoryId',rules=('R15',))
a('ADM-CAT-06','GET','/mall4cloud_product/admin/category/platform_categories','平台分类树供选择','分类',res=arr(R('Category'),'平台树',hi=500),roles=BOTH,p='P2',rules=('R15',))
a('M-CAT-07','GET','/mall4cloud_product/admin/category/shop_categories','本店分类树供选择','分类',res=arr(R('Category'),'本店树',hi=500),roles=MER,p='P2',rules=('R15',))
obj('CategoryStatusInput',{'categoryId':ID,'status':STATUS,'version':VER})
a('ADM-CAT-08','PUT','/mall4cloud_product/admin/category/category_enable_or_disable','分类启停','分类','CategoryStatusInput','Category',BOTH,'P2',rules=('R15',),permission='category:write',note='PLATFORM才可修改scope=PLATFORM；商家仅本店scope=SHOP。停用传播不可售，恢复仍要综合审核/店铺状态。层级/父引用/环必须校验。')
crud('ADM-ATTR','/mall4cloud_product/admin/attr','商品属性','属性','Attribute','AttributeWrite','attrId',rules=('R15',))
a('ADM-ATTR-06','GET','/mall4cloud_product/admin/attr/get_attrs_by_category_id','按分类取可用属性','属性',res=arr(R('Attribute'),'属性'),roles=BOTH,p='P2',params=[q('categoryId',ID,True)],rules=('R15',))
crud('P-BRAND','/mall4cloud_product/platform/brand','品牌','品牌','Brand','BrandWrite','brandId',PLAT,('R15',))
obj('BrandStatusInput',{'brandId':ID,'status':STATUS,'version':VER})
a('P-BRAND-06','PUT','/mall4cloud_product/platform/brand/update_brand_status','品牌启停','品牌','BrandStatusInput','Brand',PLAT,'P2',rules=('R15',),permission='brand:write')
a('ADM-BRAND-07','GET','/mall4cloud_product/admin/brand/get_brand_by_category_id','选分类关联品牌','品牌',res=arr(R('Brand'),'未绑定分类品牌亦按规则可选'),roles=BOTH,p='P2',params=[q('categoryId',ID,True)],rules=('R15',))
a('M-STOCK-01','GET','/mall4cloud_product/m/inventory/page','本店SKU库存台账','库存',res=('page','Inventory'),roles=MER,p='P2',params=FILTERS+[q('spuId',ID),q('lowStockOnly',flag('只低库存'))],rules=('R03','R15'),permission='inventory:read')
a('M-STOCK-02','POST','/mall4cloud_product/m/inventory/adjustments','补充或有理由盘点库存','库存','StockAdjustment','Inventory',MER,'P2',rules=('R03','R15'),errors=('VERSION_CONFLICT','STOCK_BELOW_RESERVED'),idem=True,permission='inventory:adjust')
a('M-STOCK-03','GET','/mall4cloud_product/m/inventory/ledger','本店SKU库存流水','库存',res=('page','InventoryLedger'),roles=MER,p='P2',params=PAGE+[q('skuId',ID,True)],rules=('R03',),permission='inventory:read')
a('M-ORD-01','GET','/mall4cloud_order/m/order/page','本店订单查询','商家订单',res=('page','MerchantOrderSummary'),roles=MER,p='P2',params=FILTERS+[q('status',ORDER),q('orderId',ID),q('startsAt',TIME),q('endsAt',TIME),q('recipientName',st('收件人姓名片段，按字面包含匹配','林',hi=80)),q('recipientPhone',st('收件人手机号数字或片段','0000',hi=20,pattern=r'^[0-9]{1,20}$')),q('recipientPhoneMatch',en('收件人手机号匹配方式，默认包含',['CONTAINS','EXACT']))],permission='order:read',errors=('VALIDATION_FAILED',),note='按当前店铺的订单收货快照过滤，姓名、手机号、状态和时间条件可组合。availableActions由服务端基于支付事实、店铺、状态和权限生成；SHIP仅是商家响应动作，不得从公共枚举推导权限。')
a('M-ORD-02','GET','/mall4cloud_order/m/order/order_info/{orderId}','本店订单详情与允许操作','商家订单',res='MerchantOrderDetail',roles=MER,p='P2',permission='order:read',note='availableActions由服务端基于支付事实、店铺、状态和权限生成；SHIP仅是商家响应动作，不得从公共枚举推导权限。')
a('M-ORD-03','POST','/mall4cloud_order/m/order/delivery','本店单次发货','商家订单','ShipInput','MerchantOrderDetail',MER,'P2',rules=('R10','R12'),errors=('ORDER_STATE_CONFLICT','TRACKING_INVALID'),idem=True,permission='order:ship',note='必须version条件更新，与已付取消互斥；已处取消退款不得发货；创建包裹/轨迹并保留审计。')
a('M-ORD-04','POST','/mall4cloud_order/m/orders/{orderId}/invoice','处理发票申请，产生测试凭证','商家订单','InvoiceProcess','InvoiceRecord',MER,'P2',rules=('R17',),permission='invoice:process')
a('M-MSG-01','GET','/mall4cloud_order/m/messages/page','本店订单及售后消息','商家消息',res='MerchantMessagePage',roles=MER,params=PAGE+[q('scope',MERCHANT_MESSAGE_SCOPE),q('unreadOnly',flag('仅查看未读',False))],errors=('FORBIDDEN','VALIDATION_FAILED'),permission='order:read 或 aftersale:read',note='按身份中的店铺隔离。传scope时须具有对应权限，省略时返回可读范围。')
a('M-MSG-02','GET','/mall4cloud_order/m/messages/unread-count','当前员工未读消息数','商家消息',res='MerchantMessageUnread',roles=MER,errors=('FORBIDDEN',),permission='order:read 或 aftersale:read',note='统计当前员工有权限读取的本店消息。')
a('M-MSG-03','PUT','/mall4cloud_order/m/messages/read','标记当前员工消息已读','商家消息','MerchantMessageRead',COUNT,MER,errors=('FORBIDDEN','VALIDATION_FAILED'),permission='order:read 或 aftersale:read',note='scope须有对应权限。仅处理已可见的本店消息，返回本次新增已读数，同一消息可重复请求。')
obj('InvoiceProcess',{'decision':en('处理结果',['COMPLETE','REJECT']),'documentFileId':nullable(ID),'reason':TEXT,'version':VER})
a('M-AFTER-01','GET','/mall4cloud_order/m/aftersales/page','本店售后队列','商家售后',res=('page','Aftersale'),roles=MER,p='P2',params=FILTERS+[q('status',AFTER)],rules=('R11',),permission='aftersale:read')
a('M-AFTER-02','GET','/mall4cloud_order/m/aftersales/{aftersaleId}','本店售后详情','商家售后',res='Aftersale',roles=MER,p='P2',permission='aftersale:read')
a('M-AFTER-03','POST','/mall4cloud_order/m/aftersales/{aftersaleId}/review','商家48小时审核','商家售后','ReviewDecision','Aftersale',MER,'P2',rules=('R11','R12'),errors=('AFTERSALE_STATE_CONFLICT',),idem=True,permission='aftersale:review',note='审核同意退货必须返回本店退货地址；符合七天自动同意不能人工拒绝；超48小时交平台，不自动打款。')
a('M-AFTER-04','POST','/mall4cloud_order/m/aftersales/{aftersaleId}/inspect','签收验货/可再售数量','商家售后','ReturnInspection','Aftersale',MER,'P2',rules=('R03','R09','R12'),errors=('REFUND_QUANTITY_EXCEEDED','FILE_NOT_READY','AFTERSALE_STATE_CONFLICT','AFTERSALE_INELIGIBLE','REFUND_EXCEEDS_PAID'),idem=True,permission='aftersale:inspect',note='最多9个不同的CLEAN/READY商家验货文件，场景和售后上下文必须匹配；文件引用与验货使用全局事务。写响应的inspectionEvidence可暂不含URL，提交后详情回读签名链接。未知事务不提前发送退款。')
a('M-AFTER-05','POST','/mall4cloud_payment/m/refunds/{refundId}/retry','原退款单查证后重试','商家售后','VersionInput','Refund',MER,'P2',rules=('R04','R09'),errors=('PAYMENT_IN_PROGRESS',),idem=True,permission='refund:retry',note='仅明确FAILED允许重试同refundId；UNKNOWN先查证，不能创建新退款总额。')
a('M-AFTER-06','GET','/mall4cloud_payment/m/refunds/{refundId}','读取本店原退款结果','商家售后',res='Refund',roles=MER,p='P2',rules=('R04','R09'),permission='aftersale:read',note='新增兼容读取接口；按登录商家店铺归属查原退款，跨店及不存在统一404。仅查询，不派发或重建退款；复用现有Refund模型。')
a('M-REV-01','GET','/mall4cloud_product/m/reviews/page','本店评价查询','商家评价',res=('page','ReviewMine'),roles=MER,p='P2',params=FILTERS+[q('replied',flag('只已回复'))],rules=('R13',),permission='review:read')
a('M-REV-02','GET','/mall4cloud_product/m/reviews/{reviewId}','本店评价详情','商家评价',res='ReviewMine',roles=MER,p='P2',rules=('R13',),permission='review:read')
a('M-REV-03','POST','/mall4cloud_product/m/reviews/{reviewId}/reply','回复本店公开评价','商家评价','ReviewReply','ReviewMine',MER,'P2',params=[{'name':'Idempotency-Key','in':'header','required':False,'description':'兼容旧客户端可省略；新客户端发送16—128位稳定键，同键同请求恢复成功，同键异请求返回冲突。','schema':st('可选业务幂等键','merchant-review-reply-0001',lo=16,hi=128,pattern=r'^[A-Za-z0-9_-]+$')}],rules=('R13',),errors=('IDEMPOTENCY_CONFLICT',),permission='review:reply',note='当前身份须有review:reply权限，按Token店铺校验APPROVED评价。请求摘要绑定reviewId、version和reply；同键同请求在版本检查前恢复，重放返回当前有权读取的评价投影，不重复回复/历史/版本。后续回复可能已覆盖旧文本，不能仅凭文本变化认定原操作失败。旧客户端省略header继续按version CAS；台账无清理任务，至少保留24小时。')
a('M-SHOP-01','GET','/mall4cloud_multishop/m/shop_detail/info','本店资料','商家店铺',res='ShopSettings',roles=MER,p='P2',permission='shop:read')
a('M-SHOP-02','PUT','/mall4cloud_multishop/m/shop_detail/info','编辑本店资料','商家店铺','ShopSettingsUpdate','ShopSettings',MER,'P2',rules=('R14',),permission='shop:write',note='营业状态不能靠商家编辑基本资料绕过平台停业决定。')
a('M-SHOP-03','GET','/mall4cloud_multishop/m/freight-rule','本店地区运费和包邮','商家店铺',res='FreightRule',roles=MER,p='P2',rules=('R16',),permission='freight:read')
a('M-SHOP-04','PUT','/mall4cloud_multishop/m/freight-rule','配置本店运费','商家店铺','FreightRule','FreightRule',MER,'P2',rules=('R16',),permission='freight:write')
a('M-SHOP-05','GET','/mall4cloud_multishop/m/return-address','本店售后退货地址','商家店铺',res=nullable(R('Address')),roles=MER,p='P2',rules=('R12',),permission='shop:read')
a('M-SHOP-06','PUT','/mall4cloud_multishop/m/return-address','设置本店售后退货地址','商家店铺','ReturnAddressWrite','Address',MER,'P2',rules=('R12',),permission='shop:write',note='单例地址归属于本店，首次version=0；服务端生成addrId并关联ShopSettings.returnAddressId，不占消费者个人地址数；已建立售后保留地址快照。')
crud('ADM-HOT','/mall4cloud_multishop/admin/hot_search','热搜词','运营内容','HotSearch','HotSearchWrite','hotSearchId')
for operation in OPS:
    if operation['id'] == 'ADM-HOT-01':
        keyword = q('keyword', st('旧版内容筛选别名；content未提供时生效', '无线耳机', lo=0, hi=100))
        keyword['deprecated'] = True
        operation['parameters'] = HOT_SEARCH_PAGE + [
            q('title', st('标题包含筛选', '课程热搜', lo=0, hi=100)),
            q('content', st('内容包含筛选', '无线耳机', lo=0, hi=100)),
            q('status', S['HotSearch']['properties']['status']),
            keyword,
        ]
        operation['note'] += ' 标题、内容、状态筛选采用AND；旧keyword仅在content未提供时作为content别名；默认每页10条，显式1—100仍可用。'
    elif operation['id'] in ['ADM-HOT-03', 'ADM-HOT-04']:
        operation['errors'] = list(dict.fromkeys(operation['errors'] + ['VALIDATION_FAILED']))
crud('ADM-BANNER','/mall4cloud_multishop/admin/index_img','轮播图','运营内容','Banner','BannerWrite','imgId',rules=('R15','R20'))
crud('M-COUPON','/mall4cloud_multishop/m/coupons','店铺券','商家营销','Coupon','CouponWrite','couponId',MER,('R06','R20'))
crud('P-COUPON','/mall4cloud_platform/p/coupons','平台券','平台营销','Coupon','CouponWrite','couponId',PLAT,('R06','R20'))
crud('M-ACT','/mall4cloud_multishop/m/activities','店铺限时活动','商家营销','Activity','ActivityWrite','activityId',MER,('R07','R19','R20'))
crud('P-ACT','/mall4cloud_platform/p/activities','平台限时活动','平台营销','Activity','ActivityWrite','activityId',PLAT,('R07','R19','R20'))
for prefix,base,read,roles in [('M-COUPON','/mall4cloud_multishop/m/coupons','Coupon',MER),('P-COUPON','/mall4cloud_platform/p/coupons','Coupon',PLAT),('M-ACT','/mall4cloud_multishop/m/activities','Activity',MER),('P-ACT','/mall4cloud_platform/p/activities','Activity',PLAT)]:
    a(prefix+'-06','POST',base+'/{id}/publish','发布券/活动排期','营销发布','VersionInput',read,roles,'P2',rules=('R06','R19','R20'),errors=('SCHEDULE_CONFLICT','RESOURCE_CONFLICT'),idem=True,permission='promotion:publish')
    a(prefix+'-07','POST',base+'/{id}/disable','停发/停止新参加','营销发布','ReasonInput',read,roles,'P2',rules=('R06','R19'),idem=True,permission='promotion:disable',note='不能抹掉已领取/使用券和成交快照；已预占资源需随订单生命周期处理；运行/已领取后仅允许不破坏权益的变更。')
for prefix,base,title,idfield,roles in [('M-STAFF','/mall4cloud_multishop/m/shop_user','店铺员工','shopUserId',MER),('P-STAFF','/mall4cloud_platform/sys_user','平台员工','sysUserId',PLAT)]:
    model=prefix.replace('-','')
    employee_shop={**ID,'description':'店铺员工所属店铺，必须与当前商家会话 tenantId 一致'} if prefix=='M-STAFF' else nullable(ID)
    required=[idfield,'nickName','hasAccount','status','version']+(['shopId'] if prefix=='M-STAFF' else [])
    obj(model+'View',{idfield:ID,'nickName':NAME,'code':nullable(st('员工编号','EMP001',hi=32)),'phoneNum':nullable(PHONE),'avatar':nullable(URL),'hasAccount':STATUS,'status':STATUS,'version':VER,'shopId':employee_shop,'roleIds':arr(ID,'角色',hi=50)},required)
    extend(model+'Update','EmployeeWrite',{idfield:ID,'version':VER},['nickName','roleIds','status',idfield,'version'])
    a(prefix+'-01','GET',base+'/page',title+'分页','员工',res=('page',model+'View'),roles=roles,p='P2',params=PAGE+[q('nickName',NAME)],rules=('R18',),permission=prefix.lower()+':read')
    a(prefix+'-02','GET',base,title+'详情','员工',res=model+'View',roles=roles,p='P2',params=[q(idfield,ID,True)],rules=('R18',),permission=prefix.lower()+':read')
    a(prefix+'-03','POST',base,'新增'+title,'员工','EmployeeWrite',roles=roles,p='P2',rules=('R18',),errors=('RESOURCE_CONFLICT',),permission=prefix.lower()+':write',note='成功data为空；按唯一工号读回列表获取身份ID和version，不把写响应当员工投影。')
    a(prefix+'-04','PUT',base,'修改'+title,'员工',model+'Update',roles=roles,p='P2',rules=('R18',),errors=('VERSION_CONFLICT','RESOURCE_CONFLICT'),permission=prefix.lower()+':write',note='成功data为空；重新读取员工及版本。')
    a(prefix+'-05','DELETE',base,'删除'+title,'员工',roles=roles,p='P2',params=[q(idfield,ID,True),q('version',VER,True)],rules=('R18',),errors=('LAST_ADMIN_PROTECTED',),permission=prefix.lower()+':delete')
for prefix,base,idfield,roles in [('M-ACC','/mall4cloud_multishop/shop_user/account','shopUserId',MER),('P-ACC','/mall4cloud_platform/sys_user/account','sysUserId',PLAT)]:
    obj(prefix.replace('-','')+'Write',{idfield:ID,**S['EmployeeAccountWrite']['properties']})
    obj(prefix.replace('-','')+'Update',{idfield:ID,**{k:v for k,v in S['EmployeeAccountUpdate']['properties'].items() if k!='employeeId'}},[idfield,'userName','status','version'])
    obj(prefix.replace('-','')+'Info',{idfield:ID,'userName':ACCOUNT,'status':STATUS,'version':VER})
    a(prefix+'-01','GET',base,'查询员工账号（不含密码）','员工账号',res=prefix.replace('-','')+'Info',roles=roles,p='P2',params=[q(idfield,ID,True)],rules=('R18',),permission='employee:account')
    a(prefix+'-02','POST',base,'设置员工登录账号','员工账号',prefix.replace('-','')+'Write',prefix.replace('-','')+'Info',roles,'P2',rules=('R18',),permission='employee:account')
    a(prefix+'-03','PUT',base,'修改员工账号/禁用/重设密码','员工账号',prefix.replace('-','')+'Update',prefix.replace('-','')+'Info',roles,'P2',rules=('R18',),errors=('LAST_ADMIN_PROTECTED',),permission='employee:account')
crud('ADM-ROLE','/mall4cloud_rbac/role','当前租户角色','RBAC','Role','RoleWrite','roleId',BOTH,('R18',))
a('ADM-ROLE-06','GET','/mall4cloud_rbac/role/list','当前租户可分配角色','RBAC',res=arr(R('Role'),'可授权角色',hi=500),roles=BOTH,p='P2',permission='role:read')
crud('P-MENU','/mall4cloud_rbac/menu','平台/店铺菜单定义','RBAC','Menu','MenuWrite','menuId',PLAT)
a('ADM-MENU-06','GET','/mall4cloud_rbac/menu/route','当前账号动态路由','RBAC',res=arr(R('Menu'),'授权菜单树',hi=500),roles=BOTH,p='P2',note='Token身份/租户约束；不能按浏览器传sysType换角色。')
a('ADM-MENU-07','GET','/mall4cloud_rbac/menu/list_with_permissions','可分配的菜单/资源权限树','RBAC',res=arr(R('Menu'),'可分配子集',hi=500),roles=BOTH,p='P2',params=[q('sysType',num('平台可选1/2，商家强制1',1,enum=[1,2]))],permission='role:write')
crud('P-RESOURCE','/mall4cloud_rbac/menu_permission','菜单按钮/API资源','RBAC','Permission','PermissionWrite','menuPermissionId',PLAT)
a('ADM-SESSION-01','GET','/mall4cloud_rbac/session','当前身份与授权上下文','RBAC',res='PermissionSession',roles=BOTH,p='P2',rules=('R18',),note='包含menuPermissionIds对应权限码；改角色使permissionVersion递增并清缓存。',permission='authenticated:self')
a('P-SHOP-01','GET','/mall4cloud_multishop/platform/shop_detail/page','平台店铺查询','平台店铺',res=('page','ShopSettings'),roles=PLAT,p='P2',params=FILTERS+[q('businessStatus',S['ShopSettings']['properties']['businessStatus'])],permission='shop:read')
a('P-SHOP-02','GET','/mall4cloud_multishop/platform/shop_detail/info','平台店铺详情','平台店铺',res='ShopSettings',roles=PLAT,p='P2',params=[q('shopId',ID,True)],permission='shop:read')
a('P-SHOP-03','POST','/mall4cloud_multishop/platform/shop_detail/create_shop','平台创建自营店/开通账号','平台店铺','PlatformShopCreate','ShopSettings',PLAT,'P2',rules=('R14','R18'),idem=True,permission='shop:create')
obj('PlatformShopCreate',{'shopName':NAME,'contactName':st('负责人','周同学',hi=20),'contactPhone':PHONE,'businessAddress':st('地址','示例路1号',hi=200),'account':R('EmployeeAccountWrite'),'type':en('平台直接创建自营店；入驻店通过申请审批',['SELF_OPERATED'])})
a('P-SHOP-04','PUT','/mall4cloud_multishop/platform/shop_detail/update_shop','平台编辑店铺资料','平台店铺','PlatformShopUpdate','ShopSettings',PLAT,'P2',rules=('R14',),permission='shop:write')
extend('PlatformShopUpdate','ShopSettingsUpdate',{'shopId':ID})
a('P-SHOP-05','POST','/mall4cloud_multishop/platform/shops/{shopId}/business-status','平台变更经营状态','平台店铺','ShopBusinessStatus','ShopSettings',PLAT,'P2',rules=('R14','R15'),idem=True,permission='shop:status',note='停业禁止新单；历史履约/售后仍必须处理；缓存/搜索同步。禁止删除历史交易店铺。')
obj('ShopBusinessStatus',{'status':S['ShopSettings']['properties']['businessStatus'],'reason':st('原因','资料到期暂停新交易',hi=500),'version':VER})
a('P-SHOP-06','PUT','/mall4cloud_multishop/platform/shop_detail/reset_shop_password','平台重设店铺管理员密码','平台店铺','ShopPasswordReset',None,PLAT,'P2',rules=('R18',),permission='shop:account',note='新密码只写，不回显；全部该账号会话失效，审计不记密码。')
obj('ShopPasswordReset',{'shopId':ID,'newPassword':SECRET,'version':VER})
a('P-APP-01','GET','/mall4cloud_multishop/p/shop_applications/page','平台入驻审核队列','平台入驻',res=('page','ShopApplication'),roles=PLAT,p='P2',params=FILTERS+[q('status',S['ShopApplication']['properties']['status'])],rules=('R14',),permission='application:review')
a('P-APP-02','GET','/mall4cloud_multishop/p/shop_applications/{applicationId}','平台申请详情/私有资质','平台入驻',res='ShopApplication',roles=PLAT,p='P2',rules=('R14',),permission='application:review')
a('P-APP-03','POST','/mall4cloud_multishop/p/shop_applications/{applicationId}/review','入驻审核并原子开通店铺账号','平台入驻','ApplicationDecision','ShopApplication',PLAT,'P2',rules=('R14','R18'),errors=('APPLICATION_STATE_CONFLICT','SHOP_NAME_EXISTS'),idem=True,permission='application:review')
a('P-AFTER-01','GET','/mall4cloud_order/p/aftersales/page','平台仲裁/超48小时队列','平台售后',res=('page','Aftersale'),roles=PLAT,p='P2',params=FILTERS+[q('status',AFTER),q('shopId',ID)],rules=('R11',),permission='aftersale:arbitrate')
a('P-AFTER-02','GET','/mall4cloud_order/p/aftersales/{aftersaleId}','平台售后证据详情','平台售后',res='Aftersale',roles=PLAT,p='P2',permission='aftersale:arbitrate')
a('P-AFTER-03','POST','/mall4cloud_order/p/aftersales/{aftersaleId}/arbitrate','平台裁定退货/退款/驳回','平台售后','Arbitration','Aftersale',PLAT,'P2',rules=('R09','R11','R12'),errors=('REFUND_EXCEEDS_PAID','AFTERSALE_STATE_CONFLICT'),idem=True,permission='aftersale:arbitrate')
a('P-MEMBER-01','GET','/mall4cloud_user/p/members/page','平台会员检索','平台会员',res=('page','MemberAdmin'),roles=PLAT,p='P2',params=FILTERS+[q('status',STATUS)],permission='member:read')
a('P-MEMBER-02','GET','/mall4cloud_user/p/members/{userId}','平台脱敏会员详情','平台会员',res='MemberAdmin',roles=PLAT,p='P2',permission='member:read')
a('P-MEMBER-03','PUT','/mall4cloud_user/p/members/{userId}','有理由编辑会员状态/等级','平台会员','MemberUpdate','MemberAdmin',PLAT,'P2',rules=('R18',),permission='member:write',note='不提供后台随意新增/删除真实消费者或直接覆盖积分；禁用立即使会话失效。积分纠错走带业务键的账务调整。')
a('P-MEMBER-04','GET','/mall4cloud_user/p/member-levels','可用会员等级字典','平台会员',res=arr(R('MemberLevel'),'后端种子等级；用于等级选择/SKU会员价配置',hi=20),roles=PLAT,p='P2',permission='member:read')
a('M-MEMBER-05','GET','/mall4cloud_user/m/member-levels','商家可配置价格的等级字典','商家商品',res=arr(R('MemberLevel'),'有效等级',hi=20),roles=MER,p='P2',permission='product:write')
a('P-REVIEW-01','GET','/mall4cloud_product/p/reviews/page','平台评价待审/举报队列','平台评价',res=('page','ReviewMine'),roles=PLAT,p='P2',params=FILTERS+[q('status',S['ReviewMine']['properties']['status'])],rules=('R13',),permission='review:audit')
a('P-REVIEW-02','GET','/mall4cloud_product/p/reviews/{reviewId}','平台评价详情','平台评价',res='ReviewMine',roles=PLAT,p='P2',permission='review:audit')
a('P-REVIEW-03','POST','/mall4cloud_product/p/reviews/{reviewId}/review','评价审核/仅一次奖励','平台评价','ReviewDecision','ReviewMine',PLAT,'P2',rules=('R08','R13'),idem=True,permission='review:audit',note='仅APPROVED公开；满足20字或1图片且合格奖励5分，每订单明细唯一；重复审核不重复赠分。')
a('P-REVIEW-04','POST','/mall4cloud_product/p/review-reports/{reportId}/resolve','处理评价举报','平台评价','ReportDecision','Created',PLAT,'P2',rules=('R13',),permission='review:audit')
obj('ReportDecision',{'decision':en('处理',['KEEP','HIDE']),'reason':st('处理理由','核对后保留评价',hi=500),'version':VER})
a('P-REVIEW-05','GET','/mall4cloud_product/p/review-reports/page','平台评价举报列表','平台评价',res=('page','ReviewReportAdmin'),roles=PLAT,p='P2',params=PAGE+[q('status',S['ReviewReportAdmin']['properties']['status']),q('reviewId',ID)],rules=('R13',),permission='review:audit')
crud('P-NOTICE','/mall4cloud_platform/p/notices','平台公告','平台运营','Notice','NoticeWrite','noticeId',PLAT,('R20',))
crud('P-EXCHANGE','/mall4cloud_product/p/exchanges','积分兑换商品','平台营销','ExchangeProduct','ExchangeWrite','exchangeProductId',PLAT,('R08',))
a('P-CONFIG-01','GET','/mall4cloud_platform/p/config/page','平台非敏感配置列表','平台配置',res=('page','Config'),roles=PLAT,p='P2',params=FILTERS,permission='config:read')
a('P-CONFIG-02','GET','/mall4cloud_platform/sys_config/info/{key}','按白名单键读取脱敏配置','平台配置',res='Config',roles=PLAT,p='P2',permission='config:read',note='key为业务配置键，不允许任意读取凭据/Token/密钥；公开站点配置另用只读投影。')
a('P-CONFIG-03','POST','/mall4cloud_platform/sys_config/save','保存白名单业务配置','平台配置','ConfigWrite','Config',PLAT,'P2',errors=('CONFIG_KEY_FORBIDDEN','VERSION_CONFLICT'),permission='config:write')
a('P-MONITOR-01','GET','/mall4cloud_platform/p/monitoring','服务监控摘要','平台监控',res=arr(R('MonitorService'),'课程服务探测'),roles=PLAT,p='P2',permission='monitor:read',note='仅读取，不能按前端URL任意探测主机；固定服务清单。原型的重复查看动作映射此GET，不新增POST查看。')
a('P-AUDIT-01','GET','/mall4cloud_platform/p/audit-logs/page','平台审计追踪','平台监控',res=('page','AuditLog'),roles=PLAT,p='P2',params=PAGE+[q('resourceId',KEY),q('actorId',ID),q('startsAt',TIME),q('endsAt',TIME)],permission='audit:read')
a('M-AUDIT-01','GET','/mall4cloud_multishop/m/audit-logs/page','本店操作审计','商家工作台',res=('page','AuditLog'),roles=MER,p='P2',params=PAGE+[q('resourceId',KEY)],permission='audit:read')
obj('SiteConfig',{'siteName':NAME,'logoUrl':URL,'agreementVersion':st('注册协议版本','2026-11',hi=32),'privacyVersion':st('隐私政策版本','2026-11',hi=32),'customerService':st('公开客服入口','在线客服'),'serverTime':TIME})
a('COMMON-001','GET','/mall4cloud_platform/ua/site-config','公开站点最小配置','公共配置',res='SiteConfig',roles=PUB,note='只返回模型白名单；不能直接开放sys_config任意key。')
obj('LegalDocument',{'type':en('文档类型',['TERMS','PRIVACY','SHOP_RULES']),'version':st('版本','2026-11',hi=32),'title':NAME,'content':st('纯文本/清洗富文本','示例商城使用说明。',hi=100000),'effectiveAt':TIME})
a('COMMON-002','GET','/mall4cloud_platform/ua/documents/{type}','协议/隐私/入驻规则内容与版本','公共配置',res='LegalDocument',roles=PUB,note='type只允许TERMS/PRIVACY/SHOP_RULES。')
obj('NotificationPreferences',{'siteMessages':flag('站内消息保留',True),'smsExpiryReminder':flag('测试/真实短信积分提醒',False),'wechatExpiryReminder':flag('已有授权的小程序提醒',False),'version':VER})
a('NOTICE-001','GET','/mall4cloud_user/a/notification-preferences','通知偏好','消息',res='NotificationPreferences',rules=('R20',))
a('NOTICE-002','PUT','/mall4cloud_user/a/notification-preferences','修改通知偏好','消息','NotificationPreferences','NotificationPreferences',rules=('R20',))
obj('WechatSubscription',{'templateId':st('服务端允许的模板ID','example-template-id',hi=128),'decision':en('用户在微信中作出的选择',['ACCEPT','REJECT','BAN'])})
a('NOTICE-003','POST','/mall4cloud_user/a/wechat/subscriptions','记录小程序订阅授权结果','消息','WechatSubscription',rules=('R20',),note='服务端验证当前绑定openid/模板白名单，不把此请求当永久授权；发送失败保留站内记录。')
obj('PointsAdjustment',{'userId':ID,'delta':num('有符号积分变动',10,lo=-1000000,hi=1000000,**{'not':{'const':0}}),'reason':st('纠错依据必填','纠正测试订单漏记积分',hi=500),'expiresAt':nullable(TIME),'version':VER},d='正调整需新批次到期时间；负调整不能侵占预占积分。真实退款负分只能由R09业务回滚产生。')
a('P-POINTS-01','POST','/mall4cloud_user/p/points/adjustments','有依据的积分纠错流水','平台会员','PointsAdjustment','PointsEntry',PLAT,'P2',rules=('R08','R09'),idem=True,permission='points:adjust')
obj('EventAck',{'eventId':KEY,'duplicate':flag('已处理过的事件',False),'acceptedAt':TIME})
a('INT-001','POST','/mall4cloud_payment/inside/events/payment','已验签渠道支付结果入站','服务间事件','NormalizedPaymentEvent','EventAck',('INTERNAL',),'P0',rules=('R02','R03','R04','R05'),errors=('CALLBACK_AMOUNT_MISMATCH','SIGNATURE_INVALID'),idem=True,note='只能由渠道适配器发出，验证channel/providerTradeId/金额/币种与尝试归属；eventId去重，验签不等于允许越状态。',permission='internal:payment-event')
a('INT-002','POST','/mall4cloud_payment/inside/events/refund','已验签渠道退款结果入站','服务间事件','NormalizedRefundEvent','EventAck',('INTERNAL',),'P0',rules=('R03','R04','R09','R12'),errors=('CALLBACK_AMOUNT_MISMATCH','SIGNATURE_INVALID'),idem=True,note='eventId/refundId去重；成功后分摊退款、券积分、在库更新只落一次。',permission='internal:refund-event')
for operation in OPS:
    if operation['id'] in ['P-MENU-01','P-RESOURCE-01']:
        operation['parameters'].append(q('sysType',num('菜单定义范围1商家2平台，缺省2；不能改变当前平台Token身份',2,enum=[1,2])))
    if operation['id']=='ADM-CAT-01':
        operation['parameters'].append(q('scope',en('平台账号缺省PLATFORM，商家强制SHOP',['PLATFORM','SHOP'])))
for model in ['MACCWrite','MACCUpdate']:
    S[model]['properties']['password']=deepcopy(merchant_password)
for model in ['PACCWrite','PACCUpdate']:
    S[model]['properties']['password']=st('平台密码6—16位','Example_123',lo=6,hi=16,writeOnly=True)
S['ShopPasswordReset']['properties']['newPassword']=deepcopy(merchant_password)
S['SiteConfig']['properties']['notices']=arr(R('Notice'),'仅启用且serverTime在排期内的公告，最多20条，按起始时间倒序',hi=20)
S['SiteConfig']['required'].append('notices')

# Final operational routing and compatibility rules, 2026-12-10.
for operation in OPS:
    if operation['path'].startswith('/mall4cloud_platform/p/activities'):
        operation['path']=operation['path'].replace('/mall4cloud_platform/','/mall4cloud_multishop/',1)
    if operation['id']=='CAT-004':
        operation['parameters'] += [q('client',en('新投影端别',['WEB','MINI'])),q('position',en('位置',['HERO','SIDE_A','SIDE_B','FLOOR']))]
        operation['response']={'anyOf':[arr(R('Banner'),'未携带client的旧投影',hi=30),arr(R('StorefrontBanner'),'携带client的新投影',hi=30)]}
    if operation['id']=='CAT-006': operation['parameters'].append(q('spuId',ID))
    if operation['id']=='M-SHOP-04': operation['request']='FreightRuleWrite'
    if operation['id']=='TRD-004':
        operation['parameters'].append({'name':'Idempotency-Key','in':'header','required':False,'description':'新客户端固定键；同键同正文恢复同一报价，同键异正文409','schema':st('稳定重报价意图键','replacement-intent-0001',lo=16,hi=128,pattern=r'^[A-Za-z0-9_-]+$')})
        operation['note']+=' 已接剩余商品券/积分重新分摊、原批次保留与差额调整；新结算版本追加保存，售后读取有效版本。未知提交使用原quoteId和提交key，由持久恢复任务重试；原支付截止不延长，过期需证明原组及孤立目标组均未支付才释放。营销开关默认关闭。'
    if operation['id'].startswith('ADM-BANNER') and operation['method']!='GET':
        operation['note']='旧写接口已拒绝；改用multishop的m/p storefront/banners版本化配置。'
        operation['errors']+=['VALIDATION_FAILED']
a('OPS-COUPON-01','GET','/mall4cloud_multishop/ua/coupons/available','商品适用候选券','运营',res=('page','ProductCoupon'),roles=PUB,params=PAGE+[q('spuId',ID,True)],note='范围过滤先于分页，不返回本人领取记录。')
a('OPS-COUPON-02','GET','/mall4cloud_user/a/coupons/eligibility','本人商品券领取资格','运营',res=('page','ProductCouponEligibility'),params=PAGE+[q('spuId',ID,True)],note='本人来自Token；claimedCount是实际实例计数。领取沿用无body的claim接口及原幂等键。')
a('OPS-HINTS','POST','/mall4cloud_order/a/cart/promotion-hints','勾选购物项逐店运费及凑单提示','运营','CartPromotionHintsInput','CartPromotionHints',rules=('R16',))
a('OPS-POLICY-GET','GET','/mall4cloud_multishop/m/service-policy','本店服务政策','运营',res='ServicePolicy',roles=MER,permission='service-policy:read')
a('OPS-POLICY-PUT','PUT','/mall4cloud_multishop/m/service-policy','CAS保存本店服务政策','运营','ServicePolicyWrite','ServicePolicy',MER,permission='service-policy:write')
a('OPS-HOME','GET','/mall4cloud_multishop/ua/storefront/home','首页有界聚合','运营',res='StorefrontHome',roles=PUB,params=[q('shopId',ROOT),q('client',en('端别',['WEB','MINI']))],note='最多10层与100商品ID；失效商品过滤，人工顺序保留，失败和空结果分开。无可见楼层时客户端使用真实分类降级。')
for role,roles in [('m',MER),('p',PLAT)]:
    for resource,model,write,update,listing in [('sections','StorefrontSection','StorefrontSectionWrite','StorefrontSectionUpdate','StorefrontSections'),('banners','StorefrontBanner','StorefrontBannerWrite','StorefrontBannerUpdate','StorefrontBanners')]:
        base='/mall4cloud_multishop/'+role+'/storefront/'+resource
        prefix='OPS-'+role.upper()+'-'+resource.upper()
        a(prefix+'-READ','GET',base,'读取首页配置','运营',res=listing,roles=roles,permission='storefront:read')
        a(prefix+'-CREATE','POST',base,'新建首页配置草稿','运营',write,model,roles,permission='storefront:write',note='写结果未知须重新读取核对，不换意图重建。')
        a(prefix+'-UPDATE','PUT',base,'CAS保存首页配置草稿','运营',update,model,roles,permission='storefront:write')
        for action in ['publish','disable','delete']:
            a(prefix+'-'+action.upper(),'POST',base+'/{id}/'+action,'首页配置'+action,'运营','VersionInput','StorefrontDeleted' if action=='delete' else model,roles,permission='storefront:write',note='动作按版本CAS，未知结果读取核对。发布不开放营销成交。')

for operation in OPS:
    if operation['id'] in ['M-ACT-01','P-ACT-01']:
        operation['parameters']=deepcopy(PAGE)+[q('keyword',st('按活动名称模糊匹配，留空时不筛选','课程',lo=0,hi=100))]
    if operation['id'] in ['M-ACT-05','P-ACT-05']: operation['note']='只允许删除本店/平台草稿，版本CAS，释放受管图片引用。'

# Hot-search management now implements the existing CAS contract; public projection stays minimal.
obj('HotSearchPublic',{'hotSearchId':ID,'content':st('启用且按seq降序的热搜词','无线耳机',hi=30)})
for operation in OPS:
    if operation['id']=='CAT-003': operation['response']=arr(R('HotSearchPublic'),'启用热搜；最多20个',hi=20)
    if operation['id'].startswith('ADM-HOT'):
        operation['note']+=' 当前实现固定平台shopId=0、商家Token租户；编辑/删除必须version CAS，GET详情也按同一作用域。新建保持未知结果读取核对；公开列表仅status=1且按seq排序。迁移550，权限adm-hot:read/write/delete。'

a('TAKE-LEVEL-CREATE','POST','/mall4cloud_user/p/member-levels','维护显式会员等级','平台会员','MemberLevelWrite','MemberLevel',PLAT,permission='member:write')
a('TAKE-LEVEL-UPDATE','PUT','/mall4cloud_user/p/member-levels','按版本修改会员等级','平台会员','MemberLevelUpdate','MemberLevel',PLAT,permission='member:write',errors=('VERSION_CONFLICT','RESOURCE_IN_USE'))
a('TAKE-PRICE','GET','/mall4cloud_product/a/sku-prices','本人SKU实时最低价','统一计价',res=arr(R('CommercialPrice'),'最多100个SKU'),params=[q('skuIds',st('逗号分隔SKU字符串ID','1001,1002',hi=2000),True)],rules=('R07','R19'))
a('TAKE-BALANCE-READ','GET','/mall4cloud_payment/p/balance/accounts/{userId}','平台只读余额账本','平台资金',res='Balance',roles=PLAT,permission='balance:read')
a('TAKE-BALANCE-CREDIT','POST','/mall4cloud_payment/p/balance/test-credits','受控测试资金入账','平台资金','BalanceTestCredit','Balance',PLAT,idem=True,permission='balance:test-credit',note='源码默认关闭，仅专用本地环境开启；需独立写权限、版本、原幂等键和原因。真实余额账本，禁止覆盖余额。')
for resource,model,path in [('PAYMENT','TestPaymentState','attempts/{attemptId}/test-result'),('REFUND','TestRefundState','test-refunds/{refundId}')]:
    a('TAKE-TEST-'+resource+'-READ','GET','/mall4cloud_payment/a/payment/'+path,'读取本人原TEST结果','测试渠道',res=model,note='仅TEST控制环境可用；绑定原业务、本人和CNY金额，持久化结果。')
    a('TAKE-TEST-'+resource+'-CONTROL','POST','/mall4cloud_payment/a/payment/'+path,'确认本人原TEST结果','测试渠道','TestChannelControl',model,idem=True,errors=('VERSION_CONFLICT','IDEMPOTENCY_CONFLICT','ORDER_STATE_CONFLICT'),note='显式TEST操作，不是实际供应商回调；终态不可改写，UNKNOWN只查原业务。')
a('TAKE-QUALIFICATION-READ','GET','/mall4cloud_multishop/p/shop_applications/{applicationId}/qualifications/{fileId}','审核范围内私有资质短时读取','平台入驻',res='QualificationRead',roles=PLAT,permission='application:read')
for operation in OPS:
    if operation['id'] in ['P-APP-01','P-APP-02']: operation['permission']='application:read'
    if operation['id']=='P-APP-03': operation['note']='审核仅账号名，可省略后自动生成；拒绝密码/status字段。APPROVE预建禁用账号与待激活店铺；申请人短信设密码后启用。重复原键恢复原审核结果，不能重复建店。'
a('TAKE-EXCHANGE-DETAIL','GET','/mall4cloud_order/a/exchange-orders/{exchangeOrderId}','本人兑换意图状态','积分兑换',res='ExchangeOrder',rules=('R08',))
for operation in OPS:
    if operation['id']=='PROMO-007': operation['note']='R08权威规则：POINT_EXCHANGE专用订单，商品/运费零现金，不叠券，不发消费奖励；原积分批次及普通库存原子预占/消费，无外部支付尝试。'
    if operation['id']=='P-SHOP-03': operation['note']='已弃用并保持FORBIDDEN，不能直接绕过资质/审核建店。替代为申请人SHOP-002/003、平台P-APP-03审核以及AUTH-016本人短信激活；不重开旧不安全写。'
    if operation['id'].startswith('P-EXCHANGE'): operation['note']+=' 真实配置/额度/CAS与审计；已发生兑换不能删除，停用可保留历史，SKU不可换绑。无引用软删SKU再次新建恢复原配置ID并递增版本。'

S['InvoiceRecord']['properties']['version']=VER
S['InvoiceRecord']['required'].append('version')
S['InvoiceRecord']['properties']['documentUrl']={'anyOf':[URL,{'type':'string','pattern':r'^/mall4cloud_order/[am]/orders/[1-9][0-9]{0,18}/invoice/document$'},{'type':'null'}],'description':'仅本人或本店可读取的TEST凭证端点，或短期私有文件签名URL；公开页面不能暴露。'}
obj('InvoiceTestDocument',{'orderId':ID,'isTest':{'type':'boolean','const':True},'title':TEXT,'invoice':R('Invoice'),'processedAt':TIME})
a('ORD-013','GET','/mall4cloud_order/a/orders/{orderId}/invoice/document','本人订单TEST凭证内容','订单',res='InvoiceTestDocument',rules=('R17',))
a('M-ORD-05','GET','/mall4cloud_order/m/orders/{orderId}/invoice','本店订单发票处理状态','商家订单',res='InvoiceRecord',roles=MER,p='P2',rules=('R17',),permission='invoice:process')
a('M-ORD-06','GET','/mall4cloud_order/m/orders/{orderId}/invoice/document','本店订单TEST凭证内容','商家订单',res='InvoiceTestDocument',roles=MER,p='P2',rules=('R17',),permission='invoice:process')
a('M-ORD-07','GET','/mall4cloud_order/m/order/{orderId}/internal-note','读取本店订单内部备注','商家订单',
  res='MerchantOrderNote',roles=MER,permission='order:read',errors=('VALIDATION_FAILED','FORBIDDEN','NOT_FOUND'),
  note='仅本店可读。首次保存前返回空备注、版本 0 和空更新时间。买家留言仍取自订单详情的 remarks。')
a('M-ORD-08','PUT','/mall4cloud_order/m/order/{orderId}/internal-note','编辑本店订单内部备注','商家订单',
  'MerchantOrderNoteInput','MerchantOrderNote',MER,permission='order:note:write',
  errors=('VALIDATION_FAILED','FORBIDDEN','NOT_FOUND','VERSION_CONFLICT'),
  note='需同时具有订单读取权限。只更新本店内部备注，使用独立版本防止覆盖，冲突后需重新读取。')
a('NOTICE-004','GET','/mall4cloud_user/a/wechat/subscriptions/templates','本次微信订阅允许模板','消息',res=arr(st('微信模板ID','configured-template',hi=128),'空列表表示尚未配置',hi=100),rules=('R20',))
S['Message']['properties']['type']['enum'].append('SECURITY')
S['MessageTarget']['properties']['type']['enum'].append('SECURITY')
