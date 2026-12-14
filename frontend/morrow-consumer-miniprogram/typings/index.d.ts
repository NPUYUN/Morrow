/// <reference path="./types/index.d.ts" />

interface IAppOption {
  globalData: {
    application: 'morrow-consumer'
    userInfo?: WechatMiniprogram.UserInfo
  }
  userInfoReadyCallback?: WechatMiniprogram.GetUserInfoSuccessCallback
}
