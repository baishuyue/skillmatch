# SkillMatch 设计系统(DESIGN.md)

> 适用范围:JavaFX 21 程序化 UI(程序构建页面 + `app.css` 全局样式)。
> 本文件是 UI 阶段 1 的落地规范:后续 UI 任务(含应用部门新增页面的统一套用)
> 照本文件执行;数字口径来自 2026-12-11 实测(WCAG 对比度按公式实算)。

## 1. 设计原则

1. **专业深蓝 + 青绿点缀 + 数据仪表盘**:主色深蓝 `#1F4E79`(信任、稳重),
   强调青绿 `#0E7C86`(数据、行动),不用紫蓝渐变、不用大面积高饱和撞色。
2. **信息优先于装饰**:颜色只用于表达语义(等级/状态/趋势),不用于无意义美化;
   装饰性元素(阴影/圆角)轻微,不参与信息层级。
3. **数字要大,文字要少**:KPI/分数/排名用大号数字 + 徽标 + 进度条表达,
   避免大段连续文字;说明文字一律放卡片底部。
4. **一套组件,到处复用**:StatCard / SectionHeader / EmptyState / Badge / DataBar /
   Icon / Toast(`ui/component/`),页面不再手写视觉结构;未重排页面自动吃到
   全局 token(保留原有 style class 名)。
5. **状态可感知**:hover / focus / selected / empty / error 全部有明确视觉表达;
   键盘 Tab 焦点在任何可交互控件上可见。
6. **不引入第三方依赖**:图标用几何字形/Region,不引 Ikonli/SVG 库;
   不使用 emoji 当图标。

## 2. 色板 token(JavaFX looked-up-colors,定义在 `app.css` 的 `.root`)

JavaFX CSS 没有 CSS 变量,用 looked-up-colors 在 `.root` 定义、全场景可引用:

| Token | 值 | 用途 |
| --- | --- | --- |
| `-color-bg` | `#F6F8FB` | 页面背景 |
| `-color-surface` | `#FFFFFF` | 卡片/表格表面 |
| `-color-primary` | `#1F4E79` | 主色:主按钮、选中态、KPI 数字、品牌字 |
| `-color-primary-strong` | `#185BBB` | 主色按压态(白字 6.46:1) |
| `-color-primary-soft` | `#E8F1FD` | 主色浅底(选中行、info 徽标底) |
| `-color-accent` | `#0E7C86` | 强调青绿:次级按钮、图表点缀(白字 4.95:1) |
| `-color-accent-soft` | `#E0F2F3` | 强调浅底 |
| `-color-text` | `#1F2D3D` | 正文 |
| `-color-muted` | `#5B6B7C` | 次要文字(白底 5.47:1,页面底 5.14:1) |
| `-color-border` | `#E2E8F0` | 边框/分隔线 |
| `-color-success` | `#16A34A` | 成功(图形柱体用) |
| `-color-success-strong` | `#15803D` | 成功文字/实心按钮(白字 5.02:1) |
| `-color-success-soft` | `#E6F7EE` | 成功徽标底(字 `#147A43`,4.85:1) |
| `-color-warning` | `#D97706` | 警告(图形) |
| `-color-warning-strong` | `#B45309` | 警告文字/实心按钮(白字 5.02:1) |
| `-color-warning-soft` | `#FFF6E0` | 警告徽标底(字 `#7A6200`,5.46:1) |
| `-color-danger` | `#DC2626` | 危险按钮/图形(白字 4.83:1) |
| `-color-danger-soft` | `#FDEBEB` | 危险徽标底(字 `#B02A2A`,5.69:1) |
| `-color-table-head` | `#EEF2F8` | 表头带 |
| `-color-table-zebra` | `#FAFBFD` | 表格斑马纹 |

色板中的硬编码十六进制只在对比度表格里出现;组件配色一律走 token,
派生色用 `derive()`(如 `derive(-color-primary, 10%)`)。

### 2.1 匹配徽标四色(保留 class 名 `match-high/good/medium/low`)

| 等级 | 底色 | 文字 | 对比度 |
| --- | --- | --- | --- |
| 高匹配 `match-high` | `#E6F7EE` | `#147A43` | 4.85:1 |
| 良好匹配 `match-good` | `#E8F1FD` | `#154FBE` | 6.37:1 |
| 中等匹配 `match-medium` | `#FFF6E0` | `#7A6200` | 5.46:1 |
| 待提升 `match-low` | `#FDEBEB` | `#B02A2A` | 5.69:1 |

## 3. 字体与字号

```css
.root {
    -fx-font-family: "Noto Sans SC", "Source Han Sans SC", "Microsoft YaHei", "SansSerif";
    -fx-font-size: 15px;
}
```

JavaFX 会按列表顺序回退:装有 Noto Sans SC 用之,否则微软雅黑,
最后 SansSerif 兜底(非中文环境下仍可显示)。

| 用途 | class | 字号 | 字重 |
| --- | --- | --- | --- |
| 页面标题 | `h1` | 22 | bold |
| 区块标题/SectionHeader 标题 | `card-title` / `section-title` | 16–17 | bold |
| KPI 大数字 | `stat-value` / `kpi-value` | 28–32 | bold |
| 正文 | 默认 | 15 | normal |
| 辅助/说明 | `muted` | 15(色 `#5B6B7C`) | normal |
| 徽标/chips | `match-badge` / `tag` | 12 | bold(badge) |

不使用小于 12px 的文字;`small` 12px 只用于纯装饰性注释。

## 4. 间距 / 圆角 / 阴影

| 项 | 值 |
| --- | --- |
| 页面左右边距 | 24(`.page` padding 已含) |
| 页面底边距 | 24 |
| 卡片内边距 | 18(`.card` padding 18) |
| 卡片间距 | 14(容器 spacing 14) |
| 卡片圆角 | 12 |
| 按钮圆角 | 8 |
| 输入框圆角 | 8 |
| 徽标圆角 | 999(胶囊) |
| 阴影 | `dropshadow(gaussian, rgba(15,23,42,0.06), 12, 0.04, 0, 4)` 仅卡片/浮层 |

## 5. 组件规范(`com.dgut.skillmatch.ui.component`)

### 5.1 StatCard(`StatCard.java`,class `stat-card`)
数据卡:图标块 + 数值 + 标签 + 说明。构造:
`new StatCard(iconGlyph, iconVariant, value, label[, desc])`;
`setValue(String)` 供异步加载回填。
- 图标块 36×36,圆角 10,soft 底 + strong 字形(`icon-primary/accent/success/warning`);
- 数值 `stat-value` 28px bold 主色;标签 `stat-label` muted;说明 `stat-desc` 12px muted。
- 旧 `kpi-card` 系列保留,未改页面继续可用。

### 5.2 SectionHeader(`SectionHeader.java`,class `section-header`)
区块头:标题(`section-title`)+ 副标题(`section-subtitle`,muted)
+ 右侧操作区(构造可变参数 Node)。
用于卡片内部替代裸 `card-title`,标题区与操作区两端对齐。

### 5.3 EmptyState(`EmptyState.java`,class `empty-state`)
空状态:圆环图形 + 标题(`empty-title` 16px bold)+ 说明(`empty-desc` muted)
+ 可选动作按钮。虚线边框卡片;替代裸文字占位。
旧 `empty` class 保留兼容。

### 5.4 Badge(`Badge.java`,class `badge` + 变体)
语义徽标,12px bold 胶囊:
- `Badge.match(MatchLevel)` → 复用 `match-badge match-{high|good|medium|low}`;
- `Badge.success/warning/danger/neutral(text)` → `badge-success/-warning/-danger/-neutral`;
- 中性灰蓝底 `#EEF2F8`、字 `#43505E`(7.34:1)。
四色徽标对比度见 §2.1。

### 5.5 DataBar(`DataBar.java`,class `data-bar`)
数据条:标签(定宽)+ 轨道(自动伸缩)+ 数值文本(定宽右对齐)。
- `DataBar.of(label, value, max, fillClass)`:文本 `value / max`;
- `DataBar.percent(label, percent, fillClass)`:文本 `percent%`;
- 填色复用 `bar-fill-blue/green/orange/teal/purple` 系列;
- 轨道高 8px 圆角 999;数值不参与进度计算(展示原值)。

### 5.6 Icon(`Icon.java`,class `icon`)
图标块:几何字形(●▲■◆★○□等,非 emoji)居中于 soft 底色块,
变体同 StatCard。页面装饰性图标统一走它,不引第三方图标库。

### 5.7 Toast(`Toast.java`,class `toast`)
轻提示:`Toast.show(node, message, variant)` 在窗口底部居中浮出,
2.6s 自动淡出,success/error 两变体;不阻塞、不抢焦点。
用于收藏等轻量操作反馈;重要业务结果仍走 `UI.info`(模态确认)。

### 5.8 页签切换条(class `tab-bar` / `tab-toggle`)
两个 Button 组成的页签切换(不用 TabPane):未选中侧 visible/managed
关闭,内容留在页面 `Page` VBox 里,保留外层 `page-scroll` 滚动与
既有布局路径(TabPane 无内建滚动,超高内容会被裁掉);
`active` 态下划线 3px 主色,#5B6B7C 未选中文字白底 5.45:1。
Button 实现保证 Tab 键焦点环(§9.2)。首用:岗位详情「岗位信息 / 竞争分析」。

## 6. 表格规范(class `table`)
- 表头带 `#EEF2F8` 平涂(含 `.column-header`/`.filler`,防 Modena 三层背景覆盖);
- 表头字 `#43505E` bold(白底 8.24:1);
- 行高 44(`-fx-cell-size: 44`),斑马纹奇数行 `#FAFBFD`;
- hover `#F1F5F9`,选中 `#E8F1FD`(选中行文字 `#1F2D3D`);
- 徽标列用 `Tables.badgeColumn`,短文本列居中;
- 空表格 placeholder 提示文字 `#9AA5B1`(仅非正文场景)。

## 7. 表单规范
- 标签 `form-label` 置于控件上方或左列;
- 输入框 class `field`:边框 `#C4CFDB` → focus 主色 + 外圈环
  (双层边框,外层 inset -2,焦点不位移内容);
- 校验错误:`form-error` 边框红 + `error-text` 文字;
- 主按钮 `btn-primary` / 次级 `btn-ghost` / 危险 `btn-danger` / 小按钮 `btn-sm`;
- 一页只有一个主按钮;破坏性操作必须 `btn-danger` + 二次确认。

## 8. 页面布局规则
- 所有内容页继承 `Page`(padding 24/24/24/16、spacing 14);
- 页面顶部:返回链接(可选)→ `h1` 标题 → 角色横幅(可选);
- KPI 行:`stat-card` 横排,`HBox.setHgrow` 均分;
- 图表区:两图 50/50,高 320–360,卡片标题 + 底部说明;
- 明细表:斑马纹 + 徽标列,双表并排时各自 `ALWAYS` 增长;
- 空数据:EmptyState,不出现裸 "暂无数据";
- 长页面走 `Navigator.scrollable`(class `page-scroll`,透明滚动条区域)。

## 9. 可访问性(硬性验收)

### 9.1 对比度(WCAG 2.1,2026-12-11 公式实算)
对非发光介质按相对亮度公式计算:
`L = 0.2126·R' + 0.7152·G' + 0.0722·B'`(线性化通道),
`ratio = (L1+0.05)/(L2+0.05)`。

| 前景 | 背景 | 比例 | 场景 |
| --- | --- | --- | --- |
| `#1F2D3D` 正文 | `#FFFFFF` 卡片 | 13.99:1 | 正文 |
| `#1F2D3D` 正文 | `#F6F8FB` 页面底 | 13.15:1 | 页面直接文字 |
| `#5B6B7C` 次要 | `#FFFFFF` | 5.47:1 | 卡片内说明 |
| `#5B6B7C` 次要 | `#F6F8FB` | 5.14:1 | 页面直置说明 |
| `#5B6B7C` 次要 | `#EEF2F8` 表头带 | 4.87:1 | 表头文字 |
| `#1F4E79` 主色文字 | `#FFFFFF` | 8.66:1 | KPI 数字/链接 |
| `#1F4E79` 主色文字 | `#EEF2F8` | 7.71:1 | chips |
| `#0E7C86` 强调 | `#FFFFFF` | 4.95:1 | 强调文字 |
| `#FFFFFF` 白字 | `#1F4E79` 主按钮 | 8.66:1 | 主按钮 |
| `#FFFFFF` 白字 | `#26466B` 主按钮 hover | 9.67:1 | 主按钮 hover |
| `#FFFFFF` 白字 | `#185BBB` 主按钮 pressed | 6.46:1 | 主按钮 pressed |
| `#FFFFFF` 白字 | `#DC2626` 危险按钮 | 4.83:1 | 危险按钮 |
| `#FFFFFF` 白字 | `#15803D` 成功按钮 | 5.02:1 | 成功按钮 |
| `#FFFFFF` 白字 | `#1F4E79` 选中导航块 | 8.66:1 | 侧栏选中 |
| 徽标四色 | 各 soft 底 | 4.85–6.37:1 | 匹配徽标 |
| `#7A6200` | `#FFF6E0` 警示底 | 5.46:1 | fallback/警示徽标 |
| `#C0392B` 错误 | `#FFFFFF` | 4.73:1 | 错误文字 |
| `#C0392B` 错误 | `#F6F8FB` | 4.44:1 → 用 `#B32424` | 页面直置错误文字 |

全部正文/次要/徽标/按钮组合 ≥ 4.5:1;
图形元素(柱体、进度条)与底色区分度 ≥ 3:1,按非文字图形对待。

### 9.2 键盘可达
- 所有 Button/ComboBox/TextField/CheckBox/Tab 默认可 Tab;
- 自绘可点 Label(返回链接、链接按钮)已配 `setCursor(HAND)`,
  重排时优先改用 Button(class `link-button`)保证 Tab 焦点;
- focus 环:按钮 focus 外圈 2px 主色环(inset -3),
  输入框 focus 双层边框(外环 inset -2),均不遮挡内容。

### 9.3 字体渲染
- 中文 Noto Sans SC → Microsoft YaHei 回退,实测无豆腐块;
- 图标一律几何字形,不依赖字体大版本图标段。

## 10. 检查清单(每次重排后)
1. 1280×780 无溢出/遮挡/截断(读 PNG 逐页走查);
2. 对比度抽验(改色必查 §9.1 表);
3. Tab 键焦点环可见(截图外手动抽验);
4. 空状态可读、错误状态可读;
5. 图表不拥挤、有数值标签;
6. 页面风格与已重排页一致(同一套 token/组件);
7. `mvn test` 484 基线全绿;`ScreenshotHarness` 重拍后逐页读图。