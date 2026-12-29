# Lazy Acres

**Minecraft 26.3 · Fabric · 1.4.2** · [中文说明](#中文说明)

Line up nine Auto Farms along a field and run the entire harvest into one chest. Each machine tends a single row, so you can start with a strip of wheat and expand one row at a time. No power or pipes required.

## Your first field

1. Pick up a hopper to unlock the recipe. Put a chest in the center, an iron hoe above it, an observer below it and one hopper on each side. One craft yields **six Auto Farms**. The hoe and hoppers cost 12 iron ingots in total. Craft the observer with 6 cobblestone, 2 redstone dust and 1 Nether quartz.
2. Stand in the field and place the machines side by side at the same height, facing you. The light on top marks the front. Each new machine harvests the next **nine blocks straight ahead** by default, including crops one block up or down.
3. Put a chest or barrel behind the last machine and plant the field. For a 9×9 field, one water source in the center leaves 80 growing spaces.

Auto Farms harvest supported mature crops and leave them ready to grow again. They do not plant empty soil or speed up growth.

**Stacking fields?** Line up the two rows facing the same way. For a three-block height difference, fill the two gaps at either end with two more Auto Farms. Both rows can share a chest on either floor.

A farm tries its back, then left, then right. With no local outlet it picks the nearest connected farm with storage. Ties favor left, right, down, then up. Gaps, corners touching diagonally and front-to-back placement do not connect farms.

Chests, trapped chests, barrels and shulker boxes touching face to face share space. Overflow skips machines such as smokers and hoppers. You can still connect them directly. If no group at the chosen farm fits the whole batch, the crop stays put. Separate groups never split a harvest.

**Red light?** Check space for produce and seeds, filters, facing, loaded chunks and claims. Above **256 farms** by default, each farm uses only its own outlets. Above 256 storage blocks, only the directly attached inventory receives items.

## Greenhouses

**Serene Seasons integration (optional)**

Out-of-season crops need a sealed room, light and warmth. Start with an Insulated Glass roof. Hang a redstone-powered Sun Lamp 1–6 blocks above the plants. Sneak and right-click a crop with an empty hand to check conditions. Without Serene Seasons, crops grow as usual and powered Sun Lamps still provide light for crop growth in enclosed rooms.

All three glasses drop themselves when mined. Insulated Glass reduces heat loss, Tempered Glass makes a clear window, and Glow Glass gives light level 15. Glow Glass does not replace a Sun Lamp.

## Installation

Install the same Lazy Acres jar on the client and server. Use Java 25+, Fabric Loader 0.20.1+ and **Fabric API 0.170.0+** for Minecraft 26.3. Remove the old standalone Greenhouse Seasons mod before upgrading.

| Optional mod | What it adds |
| --- | --- |
| Open Parties and Claims (OPAC) 0.33.0+ | Checks crops, intermediate farms and storage against the initiating farm's claim. Unclaimed targets are allowed. **Without OPAC there are no claim checks.** |
| Croptopia and Farmer’s Delight Refabricated | Additional supported field crops. Either can be installed independently. |
| Serene Seasons | Seasonal growing limits and greenhouse temperature checks. |
| Fusion 1.3.0+ (client) | Connected textures for matching glass blocks. |

Set `max_network_size` (1–1024) in `config/lazy_acres.properties` and restart. Old `max_relay_hops` values, including 0, are preserved and ignored. Farms placed before 1.4.0 keep their centered area and send only along their own row until you break and place them again. Existing single-lane farms gain vertical relays automatically.

## 中文说明

**九台农机，一只箱子。** 站在田里沿田边同高并排摆放，顶灯朝田，末台背后放箱子或木桶。每台默认收正前方 9 格、宽 1 格，上下各兼顾 1 格。9×9 的田在正中心放一格水，剩下 80 格都能种。

拿到漏斗后解锁配方。上排中间放铁锄，中排依次放漏斗、箱子、漏斗，下排中间放侦测器。每批做出 **6 台**，共用 12 个铁锭。合成侦测器还需要 1 个下界石英、2 份红石粉和 6 块圆石。

**两层田也能共用箱子。** 两排农机同向，高度相差 3 格时，在任一端用 2 台农机补齐竖列。箱子放在任意一层。左右、上下紧贴就能接力，前后和斜角不连通。

农机先试自己的背面、左侧、右侧。没有本机出口时，选最近的出货机。同距按左、右、下、上优先。箱子、陷阱箱、木桶和潜影盒面贴面即可共用空间。先填入口，再向相邻储物容器溢出。烟熏炉、漏斗等设备仍能直连，只接在箱子旁时不会收到农机溢出的收成。选中的出货机没有一组能装下整批，就把作物留在田里。空地仍需自己种。

**亮红灯时**先查库存、过滤、朝向、区块和领地。每网默认最多 256 台，超限后各用本机出口。每组存储超过 256 格时只写直连容器。修改服务端 `config/lazy_acres.properties` 的 `max_network_size` 后重启生效。旧 `max_relay_hops` 保留但不再生效，包括原来的 0。

服务端和客户端都装同一版 Lazy Acres 和 Fabric API。**OPAC 可选，未安装时不检查领地。**

**Serene Seasons 联动（可选）**

装四季后，反季作物需要封闭、够亮且够暖。可用保温玻璃封顶，在作物上方 1–6 格挂通电的太阳灯。潜行空手右击反季作物可查温室状态。没装四季时，作物照常生长，通电的太阳灯仍能在封闭房间内为作物提供生长照明。

已有的单列农机升级后自动支持上下接力。1.4.0 之前放置的旧机仍居中扫描，自己发货只走同层左右，拆下再放就能改用单列和上下接力。

[GitHub](https://github.com/church06/LazyAcres) · [Issues / 问题反馈](https://github.com/church06/LazyAcres/issues) · [Changelog / 更新记录](CHANGELOG.md) · [MIT License](LICENSE)

© 2026 SDesolator. AI tools assisted with code, testing, artwork and documentation. / 代码、测试、美术和文档使用了 AI 辅助。
