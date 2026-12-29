# Lazy Acres

## 1.4.2 · Connected farms and storage / 农机联网与相邻库存

- Connect same-facing machines sideways or vertically. Either end of a stacked field can link the floors. Centered legacy farms still send along their own row.
- Only adjacent storage boxes share overflow. Smokers and hoppers still work when connected directly. Oversized networks keep local outlets, and oversized groups keep the directly attached inventory.
- Cached networks replace the hop limit. Set `max_network_size` to 1–1024 (default 256). Old `max_relay_hops` settings, including 0, are ignored. No save conversion is needed.

- 同向单列农机左右、上下紧贴就能联网，两层田从哪端连都行。旧居中机发货仍只走同层。
- 优先用本机，否则选最近的出货机。箱子、陷阱箱、木桶和潜影盒可以合组。烟熏炉、漏斗等设备只在直连时接货。网络超限保留本机出口，存储组超限保留直连容器。
- 缓存网络和出口。`max_network_size` 默认 256 台，可设 1–1024。旧 `max_relay_hops` 原样保留，不再生效，包括 0。无需迁移存档。

## 1.4.1 · Optional claims support / 领地兼容改为可选

- Fabric API is the only required mod for Minecraft 26.3 Fabric. If Open Parties and Claims is installed, its checks still cover crops, every relay and both halves of a double chest. An unavailable OPAC service blocks the affected operation. Without OPAC, farms do not check claims.
- The Auto Farm recipe now uses an observer in the bottom center. A hopper still unlocks it, and one craft still yields six machines. The hoe and hoppers cost 12 iron ingots in total. Craft the observer with 6 cobblestone, 2 redstone dust and 1 Nether quartz.
- Farm range, relay distance, greenhouse settings and saved blocks are unchanged. Install the same version on both sides.
- Added a mod icon, author information and an MIT license. Updated the Java package name and removed an unused texture.

- 现在只需 Fabric API。安装 OPAC 时仍会检查作物、沿途农机和大箱子的两半。OPAC 已加载但接口异常时，本次操作会停止。未装 OPAC 时不做领地检查。
- 自动农机配方下排中间改用侦测器。仍由漏斗解锁，每次合成 6 台，共用 12 个铁锭。合成侦测器还需要 1 个下界石英、2 份红石粉和 6 块圆石。
- 收获范围、接力距离、温室配置和存档保持原样。客户端和服务端请一起更新。
- 补充模组图标、作者信息和 MIT 许可证，更新 Java 包名并移除未使用的贴图。

## 1.4.0 · A row at a time / 一机一列

- Newly placed Auto Farms harvest a single lane up to nine blocks long by default. Machines already in the world retain the old centered area until replaced.
- One craft yields six machines. Nine farms can share a single chest for a 9×9 field.
- 新放的农机默认收正前方 9 格。旧机在原位保持居中扫描，拆下再放改用单列。一次合成 6 台。9 台并排可共用一个箱子。
