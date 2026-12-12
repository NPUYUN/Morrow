# 素材来源

`miniprogram/assets/products` 的6张JPEG复制自本仓库Web原型，原文件的来源注释保留。2026-11-28从Unsplash获取，用于本轮离线合成商品展示；正式商品使用商家资料。授权记录见[原型素材来源](../../docs/原型素材来源.md)。

| 文件 | 原始来源 |
| --- | --- |
| headphones.jpg | https://images.unsplash.com/photo-1505740420928-5e560c06d30e |
| watch.jpg | https://images.unsplash.com/photo-1523275335684-37898b6baf30 |
| sneakers.jpg | https://images.unsplash.com/photo-1542291026-7eec264c27ff |
| camera.jpg | https://images.unsplash.com/photo-1516035069371-29a1b244cc32 |
| perfume.jpg | https://images.unsplash.com/photo-1541643600914-78b084683601 |
| coffee.jpg | https://images.unsplash.com/photo-1495474472287-4d71bcdd2085 |

`assets/icons`为本轮编写的SVG线性图标，17张48×48 PNG由`scripts/generate-icons.mjs`使用现有Playwright/Chromium栅格化。颜色沿用`docs/DESIGN.md`。SVG为可维护源文件，PNG用于微信原生tabBar和image；PNG元数据记录对应SVG与生成脚本来源。

生成命令在仓库根目录执行`node frontend/morrow-consumer-miniprogram/scripts/generate-icons.mjs`；可通过`PLAYWRIGHT_EXECUTABLE_PATH`指定已有Chromium。重新生成后需补回来源元数据。当前23张栅格素材来源扫描均通过。
