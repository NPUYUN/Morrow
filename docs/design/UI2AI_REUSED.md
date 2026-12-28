# 鑫动商城 UI2AI 组件参考记录

参考来源为 UI2AI 的 `kb/index/index.jsonl` 和各条目的离线预览。[打开 UI2AI Gallery](<D:/Projects/UI2AI/kb/gallery.html>)。

| 编号与名称 | 项目内位置 | 方式 | 预览 | 可替换候选 |
| --- | --- | --- | --- | --- |
| ui-0229 傲娇躲猫猫 | [HomeSidePosters.vue](../../frontend/morrow-web/src/components/HomeSidePosters.vue) 的海报假关闭键 | 仅参考躲闪反馈，以 Vue 状态和 CSS 实现按下回弹、换位 | [预览](<D:/Projects/UI2AI/kb/items/ui-0229/preview/index.html>) | ui-0235 重力回弹，原位按下与释放。ui-0232 水银分身，从按钮展开多个反馈点。 |
| ui-0238 弹跳三点 | [LoadingDots.vue](../../frontend/morrow-web/src/components/LoadingDots.vue) 和 [HomeView.vue](../../frontend/morrow-web/src/views/HomeView.vue) 的轮播等待区 | 仅参考三点错峰弹跳。根据现有的接口状态进入和退出等待 | [预览](<D:/Projects/UI2AI/kb/items/ui-0238/preview/index.html>) | ui-0240 果冻吞球，以吞入和吐出表示循环。ui-0244 积木拼合，以块状单元转正入位表示等待。 |
| ui-0190 Motion 弹簧微交互与共享展开 | [store.scss](../../frontend/morrow-web/src/consumer/store.scss) 的商品卡、[market.scss](../../frontend/morrow-web/src/consumer/market.scss) 的轮播、[HomeSidePosters.vue](../../frontend/morrow-web/src/components/HomeSidePosters.vue) 的入场与收起 | 仅参考短行程和回弹节奏，用 CSS 缓动和 Vue 过渡重新实现。商品图片解码后淡入 | [预览](<D:/Projects/UI2AI/kb/items/ui-0190/preview/index.html>) | ui-0188 科技悬停卡，强调鼠标悬停反馈。ui-0235 重力回弹，强调按压深度与松开回弹。 |
| ui-0188 科技悬停卡 | [HomeQuickLinks.vue](../../frontend/morrow-web/src/components/HomeQuickLinks.vue) 的首页快捷入口 | 仅参考悬停层次。换成商城橙色描边、短位移和照片局部放大，手机和减少动效模式不播放位移动效 | [预览](<D:/Projects/UI2AI/kb/items/ui-0188/preview/index.html>) | ui-0190 Motion 弹簧微交互与共享展开，可加强按压回弹。ui-0235 重力回弹，可只保留按下与松开反馈。 |

以上条目及候选在索引中均为 `compliance=clear`、`commercial=allowed`。组件使用项目自身素材和新写的 Vue/CSS。原条目许可均为 MIT。如果引入原包代码或实质部分，需随代码保留原版权和完整许可声明。

来源为 `xiaxia-motion/xiaxia-motion-library` 的 `a590b58`，对应归档为 `zips/29-button-dodge.zip`、`zips/30-loading-dots.zip`、`zips/25-tool-motion.zip` 和 `zips/23-card-tech.zip`。原版权为 © 2026 夏夏的AI灵感。许可原文分别见条目内的 `evidence/LICENSE.txt`。

首页领券和积分兑换使用本项目生成的实拍风格素材。橙色纸质优惠券和礼盒、金属积分币分别存于 [home-coupons.webp](../../frontend/morrow-web/src/consumer/home-coupons.webp) 和 [home-points.webp](../../frontend/morrow-web/src/consumer/home-points.webp)，均为 480 × 320 WebP。

Gallery 可按编号、名称或标签检索。选定替换项后，可以直接用编号指定替换。
