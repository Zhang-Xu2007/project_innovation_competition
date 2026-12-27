# 记忆锚点 · 04 玻璃浮层（第三版）

依据 concepts/4-glass-home.png、4-glass-detail.png 与独立评审。首页用明亮青蓝色海浪衬托灯塔，详情展开同一张灯塔照片。顶部和底部固定，滚动查看草稿与最近记忆。图片加载期间显示浅蓝底和进度指示器。照片均在后台解码，页面间复用。

## 浅色主题

|Material 3 角色|色值|用途|
|---|---|---|
|primary / onPrimary|#005BC4 / #FFFFFF|创建、导出、选中项和照片白字|
|surface / onSurface|#FFFFFF / #03090E|正文、列表、玻璃文字、导航选中底|
|surfaceContainerLow|#FAFFFF|玻璃基色|
|surfaceContainerHigh|#D8EAFF|加载占位、AI 标签|
|onSurfaceVariant|#405066|最近记忆日期|
|secondaryContainer / onSecondaryContainer|#DEEEFF / #00478D|编辑按钮底和文字|
|surfaceContainerLowest / surfaceContainer / surfaceContainerHighest|#FFFFFF / #EAF5FF / #CBDEF0|加载轨道、系统栏渐变、深层容器|
|outline / outlineVariant|#5F7589 / #B9CEDE|边线和正文分隔线|
|scrim|#082037|首页标题渐变末端 69%|

中文用系统字体，跟随系统字号。M3 headlineMedium 28sp 粗体用于记忆标题，titleLarge 22sp 粗体用于应用名和分区，titleMedium 16sp 用于缩略图标题和数量，bodyLarge 16sp/24sp 用于正文，bodyMedium 14sp 用于日期地点，labelLarge 14sp 用于草稿、标签和操作，labelMedium 12sp 用于导航。

## 布局与组件

- 照片全屏铺到透明状态栏和手势条后方，内容按 safeDrawing 避让。Scaffold 实测上下栏并将内边距交给滚动区，无固定末尾占位。水平边距 12dp，分区间距 16dp，图间距 10dp，栏外间距 8dp。大卡圆角 18dp，缩略图 10dp，草稿和主按钮胶囊形，触控目标至少 48dp，导航项之间至少 8dp。
- 首页顶部应用栏含搜索和设置。宽高比 1.5∶1 的主卡可点开详情，元数据图标配竖线。草稿入口单列数量和方向图标。白底双列最近记忆提供照片、标题和日期。缩略图宽高比 1.42∶1，海边餐桌锚定底部，维港保留中央天际线。向上滑动查看四月的两张记忆。底栏为首页、创建记忆、我的，首页返回顶部，创建是动作，其余两项为导航目标。
- 详情含返回栏、标题与日期地点玻璃层、白底正文卡、浅蓝 AI 标签及分隔线、实色编辑与导出按钮，导出采用托盘上箭头。详情海景以横向 75%、纵向底部为锚点放大至 118%，让灯塔进入画面上部。返回恢复首页滚动位置。示例时间和故事虚构，未接业务的操作通过 Snackbar 反馈。
- 设置 → 显示 → 减少透明效果预留开关。启用时关闭采样并换成不透明 surfaceContainerLow。原型中仅预留入口。测试参数 glassRadius 可传 20、10 或 0，0 在 API 31 以上保留原着色并绕过 Haze，区别于减少透明效果。

## 系统栏

根据 [Android 系统栏保护示例](https://developer.android.com/develop/ui/compose/system/system-bars)，状态栏保持透明，深色图标下方绘制 1.2 倍状态栏高度的浅色 surfaceContainer 渐变，不透明度由 100% 经 80% 过渡到 0。底部采用镜像渐变，API 29 起保留系统三键导航对比度保护。照片延伸到安全区后方，保护层不参与 Haze 采样。

## 玻璃与可读性

参考 [material-3-frosted 的 glass-effects.md](https://github.com/marodriguezd/material-3-frosted/blob/39cea435c49a48f285f93046b0c68172a0b7189f/skills/material-3-frosted/references/glass-effects.md)，未安装。

仅照片上的顶部栏、草稿入口、底部导航和标题浮层允许玻璃。正文、列表始终实色。单一照片 hazeSource，hazeBlur 封装 hazeEffect，HazeBlurStyle.Material3 取 surfaceContainerLow，20dp 起调，Performance 采样，关闭噪点，禁止 Modifier.blur。顶栏着色 50%，波纹复杂处（草稿、底栏、详情标题）60%，1dp 白色细边。详情标题压在深色礁石上，API 31 以上额外叠 24% 白色 surface。首页主卡在文字上方留出 56dp 的透明至 69% 深色渐变，所有文字均在渐变结束处下方。API 26–30 显式关闭模糊，禁用 RenderScript，fallbackColorEffect 使用 95% 同色蒙层。

普通文字至少 4.5∶1，大字至少 3∶1。灯塔照片含纯白高光，海浪最亮为 #FCFDFF。按 sRGB 合成，50% 蒙层的深色字在白底为 19.94∶1，黑底为 5.02∶1。首页白字在纯白照片叠加深色遮罩后为 5.99∶1。选中导航蓝字配实色白底为 6.38∶1。

## 本地照片

按 [Pexels 许可](https://www.pexels.com/license/) 使用，图片取自 Pexels CDN，资源放在 drawable-nodpi。海浪在 CDN 预裁成竖幅，避免解码屏幕以外的横向区域。餐桌运行时二倍采样，夜景采用横幅裁切，保留天际线。

- waves.jpg · 1080×2160 · [one second before sunset，青蓝海浪](https://www.pexels.com/photo/stunning-tropical-beach-with-turquoise-waves-31934674/)
- coast.jpg · 1080×1440 · [Petra Nesti，波尔图灯塔](https://www.pexels.com/photo/lighthouse-by-the-sea-17343033/)
- table.jpg · 1080×1440 · [tomris，海边桌椅](https://www.pexels.com/photo/chairs-by-a-table-with-a-sea-view-16499900/)
- city.jpg · 1080×734 · [Jimmy Chan，维多利亚港](https://www.pexels.com/photo/buildings-city-color-colorful-949385/)
- beach.jpg · 1080×1080 · [Asad Photo Maldives，沙滩树荫](https://www.pexels.com/photo/sandy-beach-by-the-turquoise-ocean-23696966/)
- dusk.jpg · 1080×1080 · [Rahime Gül，黄昏海边座椅](https://www.pexels.com/photo/black-wooden-table-and-chairs-on-beach-13541887/)
