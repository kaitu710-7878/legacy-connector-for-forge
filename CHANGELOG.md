# Changelog / 変更履歴

## 1.0.0-rc27

### English
- Fixed a Mojang-red screen flash and 80+ OpenGL `HIGH` errors during world loading introduced in `1.0.0-rc26`:
  - `WindowPulse` previously called `ImmediateWindowHandler.renderTick()` whenever `Minecraft.getInstance().getOverlay() == null`, which also matched world loading (`LevelLoadingScreen`) when `GeneratedPack` built `PackType.SERVER_DATA` packs on the render thread after Forge's early display had already handed off to Minecraft.
  - Restricted `WindowPulse` so `ImmediateWindowHandler.renderTick()` only runs while `LegacyLifecycle.isRegistrationOpen()` is `true` (startup registration before early-display handoff), limited `GeneratedPack`'s pulse calls to `PackType.CLIENT_RESOURCES`, and added `BufferUploader.reset()` after `EarlyPackProgress.repaint(...)` restores OpenGL bindings.
- Improved HUD rendering stability with **ImmediatelyFast** (`hud_batching`) and modern HUD overlays (such as **Chloride**'s FPS/memory overlay):
  - `RenderContext.beginGui` now flushes `GuiGraphics` (triggering ImmediatelyFast's HUD batch flush under clean vanilla GL state) before entering an outermost legacy HUD callback, preventing legacy GL state changes from force-flushing modern HUD batches mid-callback.
  - `RenderContext.end` now flushes `GuiGraphics` before restoring matrices and GL state on outermost GUI frames so legacy HUD draws never leak into subsequent modern overlays.

### 日本語
- `1.0.0-rc26` で発生していた、ワールドログイン読み込み中に画面が一瞬真っ赤に染まる不具合および 80 件以上の OpenGL `HIGH` エラーを修正：
  - `WindowPulse` が `Minecraft.getInstance().getOverlay() == null` のときに `ImmediateWindowHandler.renderTick()` を呼んでいたため、Forge の早期表示ウィンドウが Minecraft へ引き渡された後のワールド読み込み中（`LevelLoadingScreen` 上で `GeneratedPack` が `PackType.SERVER_DATA` を構築する際）にも早期表示の描画が実行され、Mojang レッドの画面クリアと OpenGL 状態破損を引き起こしていました。
  - `WindowPulse` で `ImmediateWindowHandler.renderTick()` を呼ぶ条件を `LegacyLifecycle.isRegistrationOpen()` が `true` の間（起動時の初期登録フェーズのみ）に限定し、`GeneratedPack` のパルス呼び出しを `PackType.CLIENT_RESOURCES` のみに制限するとともに、`EarlyPackProgress.repaint(...)` の GL 状態復元後に `BufferUploader.reset()` を呼ぶようにしました。
- **ImmediatelyFast**（`hud_batching`）および **Chloride** の FPS／メモリ表示等の現代 HUD オーバーレイ併用時のレンダリング安定性を改善：
  - `RenderContext.beginGui` の最外層突入時に `GuiGraphics.flush()` を実行するようにし、レガシー HUD ハンドラが GL 状態を変更する前にバニラ／現代 MOD 側の保留 HUD バッチを正常な GL 状態でフラッシュするようにしました。
  - `RenderContext.end` の最外層 GUI フレーム終了時にも行列・GL 状態復元前に `GuiGraphics.flush()` を実行し、レガシー HUD の描画が後続の現代オーバーレイへ漏れ出さないようにしました。

## 1.0.0-rc26

### English
- Comprehensive performance overhaul across startup, memory footprint, GC pressure, world loading, and post-login stability while preserving 100% of legacy mod behavior and optimization-mod compatibility (**ModernFix**, **FerriteCore**, **Embeddium**, **Radium / Canary**, **FastChunkGen**, **Chloride**, **Collections of Optimizations**, **ImmediatelyFast**, **AllTheLeaks**, etc.):
  - **Startup speed & Windows "Not Responding" prevention:**
    - Added throttled main/render-thread window event pumping (`WindowPulse`, `EarlyPackProgress` support for Forge 1.20.1's `fmlearlydisplay`, and throttled `TranslationPool.heartbeat()` across all `LegacyModLocator` discovery/cross-version/split-package passes) so multi-second legacy mod lifecycle phases (`LegacyLifecycle`) and generated resource pack builds (`GeneratedPack`, `Assets1710`) keep the window responsive.
    - Eliminated redundant full-ZIP scans of all modern 1.20.1 mod jars in `LegacyModLocator` (`isPatchedGameJar` now short-circuits on `META-INF/mods.toml` / `neoforge.mods.toml` / `fabric.mod.json` and skips already-located archives; cached `mods.toml` mod IDs and legacy `.class` entry lists across `fmlIdRenames`, `modernRequiredLibraries`, `crossVersionPackages`, and `classesOfOtherVersions`).
    - Accelerated 1.7.10 sprite/resource lookups in `LegacySprites.ModResources`: skipped vanilla pack probes for non-`minecraft` namespaces, added build-scoped negative caching, and avoided full stack-trace construction and warning spam on routine optional `.png.mcmeta` animation probes.
    - Scoped `ClassPreloader` to active legacy MC families (`1.7.10` / `1.12.2`) and core Minecraft/Forge/FML shims, skipped classes whose direct hierarchy references absent optional mods (eliminating `EventSubclassTransformer` `ClassNotFoundException` stalls), freed temporary class-header graphs before bootstrap, and capped worker threads to avoid starving Mixin's global transformer lock.
  - **Memory leak fixes & resident heap reduction:**
    - Fixed a permanent heap leak in 1.12.2 `Stacks1122.view`: cached live `1.12.2 ItemStack` views previously held a strong `mcc$backing` reference back to their `WeakHashMap` key (`net.minecraft.world.item.ItemStack`), preventing GC of every viewed stack and its NBT snapshots for the entire session. Live views are now stored directly on the modern `ItemStack` (`ItemStackCapabilities1122Mixin` / `CapabilityHolder`, with weak-backing fallback when unmixed), allowing immediate young-gen GC when the modern stack is discarded.
    - Fixed `PackSpill` retaining tens of MBs of generated JSON/PNG `byte[]` arrays when **ModernFix** (`dynamic_resources`) is installed: `PackSpill.spillAll` now spills cacheable pack entries eagerly in one 64 KB buffered sequential pass and nulls heap references immediately without waiting for a first `.get()` read.
    - Removed unused `RecipeBridge.jsonOf` AST retention, released `ItemBridge1122.NAME_SAMPLES` (up to 8 MB) immediately after the initial post-bake item name diagnostic scan, cleared `NeiBridge.RAW_LOOKUPS` after handler recipe promotion, and freed all `CraftingStations` bytecode scan caches (`FILE_BYTES`, `PACKAGES`, `CRAFTS`, `LOOKUPS`, `CONTAINERS`) as soon as stations are resolved.
  - **World load, post-login stability & runtime GC churn reduction:**
    - Eliminated the severe ~11-second post-login freeze, TPS/FPS drop, and memory spike in singleplayer: client-only `NeiBridge.loadConfigs()` (`NEI*Config.loadConfig()` pruning hidden NEI recipes from `CraftingManager`) no longer tricks `LegacyRecipeSync` on the Integrated Server into running a full `server.reloadResources(...)` datapack reload and second full JEI rebuild 10 seconds after joining a world.
    - Slashed `NeiBridge` client login stalls (~2.8 s -> sub-100 ms range) by precomputing `Candidate` machine-word bonuses and token arrays (eliminating tens of millions of repeated substring checks in `bestMatch`) and caching handler recipe listings and `Presentation` results across reloads; restricted `CraftingStations` bytecode scans to translated legacy mod jars.
    - Rewrote `RecipeSyncGuard` (`OnDatapackSyncEvent`) to reuse a single `FriendlyByteBuf` and memoize validated `Recipe<?>` instances weakly instead of allocating tens of thousands of unpooled Netty buffers on world load / player login, and moved `Degraded.finish` report generation & disk writes to a background daemon thread.
    - Eliminated per-event String concatenation (`"legacy event handler " + name`) and `ConcurrentHashMap` `POSTED.contains` checks on `ReflectiveEventBus.post` (`SafeLog.repairAfter(prefix, detail)` zero-allocation fast path + cached `DispatchPlan` arrays), extended O(1) `LegacySlot` / `LegacyStateSlot` fields to 1.12.2 (`EntityBridge1122.wrap`, `WorldBridge1122.wrap`, `StatesBridge1122.toLegacy`), added lock-free variant lookups on `ItemBridge1122`, and switched read-only 1.12.2 item capability queries (`ItemCapabilities1122`, `EnergyBridge1122`) to reuse cached live views instead of cloning `ItemStack` + NBT on every query.

### 日本語
- レガシー MOD の挙動および各種最適化 MOD（**ModernFix**・**FerriteCore**・**Embeddium**・**Radium / Canary**・**FastChunkGen**・**Chloride**・**Collections of Optimizations**・**ImmediatelyFast**・**AllTheLeaks** 等）との互換性を 100% 維持したまま、起動時間・メモリ使用量・GC 周期・ワールドロード・ログイン直後の安定性を全面的に最適化：
  - **起動高速化および「動作が停止しました（応答なし）」の解消：**
    - クライアントのメイン／レンダースレッドで長時間同期実行されるレガシー MOD ライフサイクル（`LegacyLifecycle`）および生成リソースパック構築（`GeneratedPack`・`Assets1710`）中に、スロットル付きウィンドウイベント処理（`WindowPulse`、Forge 1.20.1 の `fmlearlydisplay` に対応させた `EarlyPackProgress`、および `LegacyModLocator` 全フェーズでの `TranslationPool.heartbeat()`）を挟み、Windows DWM の応答なし停止を防止しました。
    - `LegacyModLocator` で現代 1.20.1 MOD の全 JAR を何度も再オープン・全エントリ走査していたボトルネックを解消（`isPatchedGameJar` で `META-INF/mods.toml` 等を即座に除外・検出済みアーカイブをスキップし、`fmlIdRenames`・`modernRequiredLibraries`・`crossVersionPackages`・`classesOfOtherVersions` 間で `mods.toml` ID と `.class` エントリ一覧をキャッシュ共有）。
    - `LegacySprites.ModResources` の 1.7.10 リソース探索を高速化：`minecraft` 以外の名前空間に対する無駄なバニラパック探索を省き、パック構築中のネガティブキャッシュおよび通常の `.png.mcmeta` アニメーション有無確認に対するスタックトレース生成・警告ログ出力の省略を実装しました。
    - `ClassPreloader` の対象を実際に読み込まれているレガシー MC 世代（`1.7.10` / `1.12.2`）およびコア shim（Minecraft/Forge/FML）に限定し、未導入の任意依存 MOD を親に持つクラスの事前ロードを除外（`EventSubclassTransformer` の `ClassNotFoundException` 負荷を解消）するとともに、一時ヘッダマップの即時解放とワーカースレッド数制限により Metaspace 使用量と Mixin グローバルロック競合を削減しました。
  - **メモリリーク修正および常駐ヒープ使用量の大幅削減：**
    - 1.12.2 `Stacks1122.view` の永続メモリリークを修正：`WeakHashMap` の値（`1.12.2 ItemStack`）が自身のキー（現代 `ItemStack`）を強参照（`mcc$backing`）で保持していたため、一度でも参照された全 `ItemStack` とその NBT コピーがセッション終了まで GC されず蓄積していました。1.7.10 と同様に現代 `ItemStack` 側のフィールド（`ItemStackCapabilities1122Mixin` / `CapabilityHolder`、Mixin 未適用テスト時は弱参照フォールバック）へ直接保持する方式に変更し、ロック競合ゼロかつ不要になり次第即座に Young GC で回収されるようにしました。
    - **ModernFix**（`dynamic_resources`）併用時に `PackSpill` が数十 MB の生成 JSON/PNG `byte[]` をヒープに抱え続ける問題を修正：初回 `.get()` 呼び出しを待たず、パック生成直後に 64 KB バッファで一括シーケンシャル書き出しして即座にヒープ参照を解放する `PackSpill.spillAll` を実装しました。
    - 未使用だった `RecipeBridge.jsonOf`（全レシピの `JsonObject` 木）の削除、初回モデルベイク後の診断用 `ItemBridge1122.NAME_SAMPLES`（最大 8 MB）の即時解放、`NeiBridge.RAW_LOOKUPS` の即時クリア、および `CraftingStations` 検出完了後のバイトコードキャッシュ群（`FILE_BYTES` 等）の完全解放を行いました。
  - **ワールドロード高速化・ログイン直後の不安定解消・ランタイム GC 負荷削減：**
    - シングルプレイでのワールドログイン約 11 秒後に発生していた大フリーズ・TPS/FPS 急落・メモリスパイクの根本原因を解消：ログイン時の JEI/EMI 起動でクライアント専用の `NeiBridge.loadConfigs()`（`NEI*Config` による非表示レシピ除外）が共有 `CraftingManager` を変更した際、10 秒後に内蔵サーバー側の `LegacyRecipeSync` が誤って `server.reloadResources(...)`（全データパック再読み込み＋JEI の二度目の全再構築）を発火させていた問題を修正しました。
    - ログイン時のレンダースレッドを約 2.8 秒ブロックしていた `NeiBridge` のカテゴリマッチングを高速化（`Candidate` の機械語ボーナス・単語配列の事前計算による数千万回の部分文字列比較の削減、およびリロード間キャッシュの追加）し、`CraftingStations` のクラス走査対象を変換済みレガシー MOD JAR のみに絞りました。
    - ワールドロード／ログイン時の `RecipeSyncGuard`（`OnDatapackSyncEvent`）で全レシピごとに `Unpooled.buffer()` を確保していた処理を単一 `FriendlyByteBuf` の再利用＋検証済みレシピの弱参照メモ化に置き換え、`Degraded.finish` のレポート集計・ファイル書き出しをバックグラウンドスレッドへ移行しました。
    - 毎ティック・毎フレーム数万回呼ばれていた `ReflectiveEventBus.post` の `finally` ブロックにおける文字列結合（`"legacy event handler " + l.name`）と `POSTED` の `ConcurrentHashMap` 参照をゼロアロケーション化（`SafeLog.repairAfter(prefix, detail)` および `DispatchPlan` 配列キャッシュ）し、1.12.2 にも O(1) フィールドキャッシュ（`LegacySlot` / `LegacyStateSlot` による `EntityBridge1122.wrap`・`WorldBridge1122.wrap`・`StatesBridge1122.toLegacy`、および `ItemBridge1122` のロックフリーバリアント参照）を拡張、さらに 1.12.2 アイテム Capability の読み取り専用クエリ（Jade・パイプ・ツールチップ等）で毎回 `ItemStack` と NBT を複製していた処理をキャッシュ済みライブビューの再利用へ最適化しました。

## 1.0.0-rc25

### English
- Enabled full coexistence between **ScalableCatsForce** (Scala 2.13 / 3) and legacy mods (such as **LittleMaidReengaged** and other 1.7.10 / 1.12.2 Scala 2.11 mods) without skipping legacy mods:
  - Fixed false-positive Scala 2.11 detection in `BundledLibraries.scanUsage`: real `.class` files are now scanned via ASM constant-pool type entries (`CONSTANT_Class`, `CONSTANT_NameAndType`, `CONSTANT_MethodType`) instead of raw ASCII substring search, eliminating false positives from string literals/package substrings (e.g. `.../zakka/...`) and JDK-relocated imports (`scala/actors/threadpool/Arrays` -> `java/util/Arrays`).
  - Added automatic private-namespace relocation (`legacyconnector/scala211/scala/`, `legacyconnector/scala211/akka/`) in `BundledLibraries`, `LegacyModLocator`, `LegacyJarTransformer`, and `LegacyRemapper`: when a pack already ships Scala 2.13/3 (e.g. `ScalableCatsForce`), bundled Scala 2.11 (+ akka) jars and legacy mod references (bytecode, string class names, `@ScalaSignature`, `META-INF/services`, `reference.conf`) are automatically relocated into `legacyconnector.scala211.*` so both Scala versions coexist cleanly in the JPMS module layer.
  - Added regression tests in `BundledLibrariesTest` covering both false-positive prevention and Scala 2.11 private-namespace relocation.
- Fixed armor not rendering on legacy 1.12.2 mobs (such as **LittleMaidReengaged FirisPatch**) when wearing vanilla or modern 1.20.1 mod armor:
  - `LayerArmorBase` previously skipped all `VanillaArmor` items unconditionally (assuming the modern renderer's armor layer would draw them), which left legacy 1.12.2 entities (`MobHost1122`) with no armor rendered. Now `VanillaArmor` is only skipped on non-`MobHost1122` entities, and `VanillaArmor#getArmorTexture` resolves real textures for both modern vanilla (e.g. netherite) and modern 1.20.1 mod armor via `IForgeItem#getArmorTexture` and `ArmorMaterial#getName`.
- Fixed items disappearing from legacy 1.12.2 entity/custom inventories (such as **LittleMaidReengaged**'s maid inventory) after saving and reloading the world:
  - `Registries1122.ITEMS.find` previously returned `null` for non-bridged modern 1.20.1 mod items (and 1.7.10 items), causing `new ItemStack(NBTTagCompound)` to deserialize them as empty on reload; it now resolves them via `Vanilla1122.standIn(modern)`.
  - `ItemStack#writeToNBT` now synchronizes live-backed stacks (`mcc$backing`) before serializing and falls back to `BuiltInRegistries.ITEM.getKey(mcc$vanillaModern)` when `getRegistryName()` is unset.
- Fixed missing (purple/black) textures on external 1.12.2 multi-model packs (such as `LittleMaidAppendPack` via **LMLibrary**'s `LMTextureResourcePack`):
  - `LegacyRuntimePacks1122#getResource` previously returned a non-null `IoSupplier` whenever `resourceExists()` returned `true` even if `getInputStream()` returned `null` (which happens when `LMTextureResourcePack` matches mixed-case paths case-insensitively and then queries `LMClassLoader` with the original mixed-case path against a translated `GAMELIBRARY` jar whose asset paths were lowercased), causing `FileNotFoundException` and blocking fallback.
  - Updated `LegacyRuntimePacks1122` and `Minecraft.mcc$runtimeExtraPackStream` to verify stream availability, fall back to the lowercased `assets/<namespace>/<path>` on the game classloader when a runtime pack claims existence but returns `null`, and return `null` instead of throwing when unavailable.

### 日本語
- **ScalableCatsForce**（Scala 2.13 / 3）とレガシー MOD（**LittleMaidReengaged** 等の 1.7.10 / 1.12.2 MOD）をスキップせず同時使用できるように修正：
  - `BundledLibraries.scanUsage` の誤検知を修正：`.class` ファイルを生の ASCII 部分一致ではなく ASM 定数プールの型参照（`CONSTANT_Class`・`CONSTANT_NameAndType`・`CONSTANT_MethodType`）で精密検査するようにし、文字列リテラルやパッケージ名の部分一致（例：`.../zakka/...`）および `LegacyRemapper` で `java/util/Arrays` に変換される `scala/actors/threadpool/Arrays` 参照による Scala 2.11 誤検知を根絶しました。
  - パックに **ScalableCatsForce** 等の別バージョン Scala が含まれている場合に、バンドルされた Scala 2.11（+ akka）ライブラリおよびレガシー MOD 側の参照（バイトコード・文字列クラス名・`@ScalaSignature`・`META-INF/services`・`reference.conf`）をプライベート名前空間（`legacyconnector.scala211.*`）へ自動リロケートして JPMS 競合なく完全共存させる仕組みを `BundledLibraries`・`LegacyModLocator`・`LegacyJarTransformer`・`LegacyRemapper` に実装しました。
  - `BundledLibrariesTest` に誤検知防止および Scala 2.11 プライベート名前空間リロケーションの回帰テストを追加しました。
- **LittleMaidReengaged FirisPatch** 等の 1.12.2 モブにバニラ防具や現代 1.20.1 MOD 防具を装備させた際に防具がレンダリングされない不具合を修正：
  - `LayerArmorBase` が現代レンダラーとの二重描画防止のため `VanillaArmor` を無条件スキップしていたため、現代防具レイヤーを持たない 1.12.2 エンティティ（`MobHost1122`）では防具が一切描画されなくなっていました。`MobHost1122` では描画するように修正し、`VanillaArmor#getArmorTexture` で現代バニラ防具（ネザライト等）および現代 1.20.1 MOD 防具の本来のテクスチャパスを解決するようにしました。
- **LittleMaidReengaged** のメイド内部インベントリ等にアイテムを持たせてセーブ＆再入場するとアイテムが消滅する不具合を修正：
  - `Registries1122.ITEMS.find` が一般の現代 1.20.1 MOD アイテム（および 1.7.10 アイテム）に対して `null` を返していたため、再読み込み時の `new ItemStack(NBTTagCompound)` で空になり消滅していました。`BuiltInRegistries.ITEM` から `Vanilla1122.standIn(modern)` で復元するように修正しました。
  - `ItemStack#writeToNBT` でライブビュー（`mcc$backing`）の最新個数・ダメージ・NBT を書き出し前に同期し、レジストリ名未設定時にも現代アイテムキーへフォールバックするようにしました。
- **LMLibrary**（`LMTextureResourcePack`）経由で読み込まれる外部 1.12.2 マルチモデルパック（`LittleMaidAppendPack` の `CV_*`・`Elsa5` 等）のテクスチャが紫黒（Missing Texture）になる不具合を修正：
  - `LMTextureResourcePack` が大文字小文字を無視して `resourceExists() == true` を返した後、元の混在パスで `LMClassLoader.getResourceAsStream` を呼ぶと、小文字化済みの変換後 `GAMELIBRARY` JAR に対して `null` が返っていました。それに対し `LegacyRuntimePacks1122#getResource` が `exists` のみで非 null の `IoSupplier` を返して `FileNotFoundException` になっていました。
  - `LegacyRuntimePacks1122` および `Minecraft.mcc$runtimeExtraPackStream` を修正し、ランタイムパックが `exists == true` でもストリーム `null` を返した場合は小文字化済みの `assets/<namespace>/<path>` をゲームクラスローダからフォールバック読み込みし、それでも見つからない場合は `null` を返して下位リソースパックへフォールバックするようにしました。

## 1.0.0-rc24

### English
- Fixed server-side `MixinApplyError` / `InvalidMixinException` crash on world load with **Canary** (`canary.mixins.json:ai.replace_streams.storage.PersistentEntitySectionManagerMixin`):
  - `META-INF/accesstransformer.cfg` previously widened vanilla's private `PersistentEntitySectionManager#processPendingLoads()` (`m_157582_`) to `public`, causing Canary's `PRIVATE @Overwrite` on `m_157582_` to fail Mixin's visibility conformity check (`cannot reduce visibiliy of PUBLIC target method`).
  - Removed `PersistentEntitySectionManager m_157582_` (and proactively `LevelChunk m_156406_` / `updateBlockEntityTicker`) from `META-INF/accesstransformer.cfg` and switched `EntityLoading` and `StaticTickers` to invoke them via cached reflective `Method` lookups (supporting both SRG and Mojang names) without altering vanilla method visibility.
  - Added regression assertions in `OptimizationAndModpackCompatTest` to ensure these private server methods are not widened by the Access Transformer.

### 日本語
- ワールド読み込み時に **Canary**（`canary.mixins.json:ai.replace_streams.storage.PersistentEntitySectionManagerMixin`）と併用すると `InvalidMixinException`（`PRIVATE @Overwrite method m_157582_ ... cannot reduce visibiliy of PUBLIC target method`）でクラッシュする不具合を修正：
  - `META-INF/accesstransformer.cfg` で本来 `private` である `PersistentEntitySectionManager#processPendingLoads()`（`m_157582_`）を `public` 化していたため、Canary 側の `private @Overwrite` が可視性チェックでエラーになっていました。
  - `META-INF/accesstransformer.cfg` から `PersistentEntitySectionManager m_157582_` および予防的に `LevelChunk m_156406_`（`updateBlockEntityTicker`）を削除し、`EntityLoading`・`StaticTickers` からバニラ可視性を変更せずキャッシュ済みリフレクション（SRG/Mojang 両名対応）で呼び出すように変更しました。
  - `OptimizationAndModpackCompatTest` に、これらの `private` メソッドが Access Transformer で `public` 化されていないことを検証する回帰テストを追加しました。

## 1.0.0-rc23

### English
- Fixed startup `ServiceConfigurationError` when **Forestry Community Edition (1.20.1)** is installed (`Provider dev.modding.legacyconnector.compat.forestry.LegacyForestryPlugin not found`):
  - Removed the stale `META-INF/services/forestry.api.plugin.IForestryPlugin` service descriptor whose implementation class was no longer present.
- Eliminated all remaining `@ModifyConstant` conflicts with native 1.20.1 mods (**Anvil Never Too Expensive (`ante`)**, **I'm Fast (`imfast`)**, **TooFast**, **Apotheosis**, **PacketFixer**, etc.):
  - Because Sponge Mixin treats `@ModifyConstant` as an exclusive injector (higher priority skips lower priority and crashes the skipped mod with `InjectionError`), converted all 21 remaining `@ModifyConstant` mixins (`AnvilMenuCostHookMixin`, `AnvilScreenCostHookMixin`, `ServerGamePacketListenerHookModern1122Mixin`, `CompressionDecoderLimitMixin`, `CompressionEncoderLimitMixin`, `Varint21FrameDecoderMixin`, `Varint21LengthFieldPrependerMixin`, etc.) to composable MixinExtras `@ModifyExpressionValue(at = @At(value = "CONSTANT", ...), require = 0)`.
  - Updated `OptimizationAndModpackCompatTest` to forbid `@ModifyConstant` across all Legacy Connector mixins and verify no stale Forestry service file remains.

### 日本語
- 現代版 **Forestry Community Edition (1.20.1)** 導入時に起動時 `ServiceConfigurationError`（`Provider dev.modding.legacyconnector.compat.forestry.LegacyForestryPlugin not found`）でクラッシュする不具合を修正：
  - 実装クラスが存在しない孤立した `META-INF/services/forestry.api.plugin.IForestryPlugin` を削除しました。
- **Anvil Never Too Expensive (`ante`)**・**I'm Fast (`imfast`)**・**TooFast**・**Apotheosis**・**PacketFixer** 等の現代 1.20.1 MOD との `@ModifyConstant` 競合クラッシュを完全根絶：
  - Sponge Mixin の `@ModifyConstant` は排他インジェクタのため、`priority = 1500` の Legacy Connector 側が `priority = 1000` の他 MOD 側をスキップさせて `InjectionError` を引き起こしていました。
  - 残っていた全 21 個の `@ModifyConstant` 使用 Mixin（`AnvilMenuCostHookMixin`・`AnvilScreenCostHookMixin`・`ServerGamePacketListenerHookModern1122Mixin`・`CompressionDecoderLimitMixin`・`Varint21FrameDecoderMixin` 等）をすべて競合しない MixinExtras `@ModifyExpressionValue(at = @At(value = "CONSTANT", ...), require = 0)` へ移行し、`OptimizationAndModpackCompatTest` に `@ModifyConstant` 全面禁止および孤立 Forestry サービスファイル検出の回帰テストを追加しました。

## 1.0.0-rc22

### English
- Fixed persistent `InjectionError` with **Nolijium**'s `@Local`-wrapped `@ModifyConstant` on `LightTexture#updateLightTexture` (`0.04F`):
  - Because MixinExtras `SugarWrapper` (`@Local`) defers `@ModifyConstant` injection past standard `@ModifyConstant` injectors regardless of `@Mixin(priority)`, `LightTextureHook1122Mixin`'s `@ModifyConstant` on `0.04F` still consumed the constant before Nolijium ran.
  - Converted all 4 `@ModifyConstant` injectors in `LightTextureHook1122Mixin` (`0.95F`, `0.05F`, `0.04F`, `0.75F`) to composable MixinExtras `@ModifyExpressionValue(at = @At(value = "CONSTANT", args = "floatValue=..."), require = 0)`, preserving the underlying constant instructions so Nolijium and other lightmap mods compose cleanly.

### 日本語
- **Nolijium** の `@Local` 付き `@ModifyConstant`（`LightTexture#updateLightTexture` の `0.04F`）との間で `priority = 1500` でも残っていた起動時 `InjectionError` を修正：
  - MixinExtras の `SugarWrapper`（`@Local`）でラップされた `@ModifyConstant` は `@Mixin(priority)` に関わらず通常の `@ModifyConstant` より後に実行されるため、`LightTextureHook1122Mixin` の `@ModifyConstant` が先に `0.04F` 定数を消費していました。
  - `LightTextureHook1122Mixin` 内の 4 つの `@ModifyConstant`（`0.95F`、`0.05F`、`0.04F`、`0.75F`）をすべて競合しない MixinExtras `@ModifyExpressionValue(at = @At(value = "CONSTANT", args = "floatValue=..."), require = 0)` に移行し、元の定数命令を壊さずに Nolijium 等と共存できるようにしました。

## 1.0.0-rc21

### English
- Fixed startup `MixinTransformerError` / `InjectionError` with **Nolijium** (`nolijium.mixins.json:lexforge20.common.LightTextureMixin`) and prevented the entire class of alphabetical-order Mixin conflicts against native 1.20.1 mods:
  - Set `"priority": 1500` at the top level of `legacyconnector.mixins.json` (and explicitly on `LightTextureNightVisionHookMixin`), so native 1.20.1 modpack mixins (which run at default `priority = 1000` and may rely on `@ModifyConstant`, `@Slice`, `@Redirect`, or `@Overwrite` anchors) apply first before Legacy Connector's hooks compose onto the target methods.

### 日本語
- **Nolijium**（`nolijium.mixins.json:lexforge20.common.LightTextureMixin`）との併用時に発生していた起動時 `InjectionError` クラッシュを修正し、現代 1.20.1 MOD とのアルファベット順 Mixin 適用競合を根本解消：
  - `legacyconnector.mixins.json` のトップレベルに `"priority": 1500` を設定（および `LightTextureNightVisionHookMixin` にも明示）することで、デフォルト `priority = 1000` で動作する現代 1.20.1 MOD の `@ModifyConstant`・`@Slice`・`@Redirect`・`@Overwrite` が常に先に正常適用され、その後に Legacy Connector のフックが安全に合成されるようにしました。

## 1.0.0-rc20

### English
- Fixed startup `MixinApplyError` / `InjectionError` crash when combined with mods using `@ModifyConstant` on vanilla methods (such as **TooFast**'s `toofast_VehicleMaxSpeed(D)D` in ATM9 and Project Infinity, as well as similar mods like Apotheosis or PacketFixer):
  - `legacyconnector.mixins.json` sorts alphabetically before `toofast.mixins.json`, so `ServerGamePacketListenerHookModern1122Mixin` (and other `@ModifyConstant` mixins) previously ran at default `priority = 1000` and consumed the constant before other mods' `@ModifyConstant` injectors could match it.
  - Raised `@Mixin(..., priority = 1500)` on all 23 `@ModifyConstant` mixins (all carrying `require = 0`), including `ServerGamePacketListenerHookModern1122Mixin`, `AnvilMenuCostHookMixin`, `AnvilScreenCostHookMixin`, `CompressionDecoderLimitMixin`, `CompressionEncoderLimitMixin`, `Varint21FrameDecoderMixin`, `Varint21LengthFieldPrependerMixin`, etc., and enforced this invariant in `OptimizationAndModpackCompatTest`.

### 日本語
- **TooFast**（`toofast_VehicleMaxSpeed(D)D`）等の `@ModifyConstant` を使用する現代 MOD と併用した際に ATM9 や Project Infinity で発生していた起動時 `InjectionError` クラッシュを修正：
  - `legacyconnector.mixins.json` がアルファベット順で `toofast.mixins.json` より先に適用されるため、デフォルト `priority = 1000` の `ServerGamePacketListenerHookModern1122Mixin` 等が定数（`100.0D` 等）を先に置換してしまい、後続 MOD の `@ModifyConstant` が定数を見つけられずクラッシュしていました。
  - `ServerGamePacketListenerHookModern1122Mixin` をはじめとする全 23 個の `@ModifyConstant` 使用 Mixin（`AnvilMenuCostHookMixin`、`AnvilScreenCostHookMixin`、`CompressionDecoderLimitMixin`、`Varint21FrameDecoderMixin` 等、`require = 0` 付き）に `priority = 1500` を設定して現代 MOD 側の `@ModifyConstant` が先に適用されるようにし、`OptimizationAndModpackCompatTest` に回帰検証を追加しました。

## 1.0.0-rc19

### English
- Fixed ATM9 / Forge 1.20.1 language provider misclassification (`ScalableCatsForce-3.3.1-build-0-with-library.jar` being moved into `mods/1.12.2/`):
  - Updated `LegacyJarInspector` (`isModernForgeServiceOrLibrary`) to recognize modern Forge 1.17+ / 1.20.1+ jars declaring `FMLModType` in `META-INF/MANIFEST.MF` (such as `LANGPROVIDER`, `GAMELIBRARY`, `LIBRARY`) or shipping modern `META-INF/services/net.minecraftforge.forgespi.*`, `cpw.mods.modlauncher.*`, or `net.neoforged.*` service files, keeping them on the native host loader.
- Fixed IC2 (1.12.2) machines displaying as `IC2.te` and IC2 ores displaying as `Deepslate IC2.resource` in Jade:
  - Registered all legacy 1.12.2 (`Legacy1122Block`) and 1.7.10 (`LegacyBlockAdapter`) blocks with `IWailaClientRegistration.usePickedResult(block)` in `LegacyConnectorJadePlugin`, so Jade's `ObjectNameProvider` resolves per-metadata and per-TileEntity names from `getPickedResult()` (`getCloneItemStack` -> `getPickBlock` / `TwinOreItem1122`) instead of falling back to the base block's single description ID.
- Fixed IC2 (1.12.2) machine GUI client synchronization failure (finished smelting/processing results not appearing when reopening the UI until clicking the output slot or completing another cycle):
  - Implemented the missing server-side `"resync"` payload handler in both `GuiBridge1122.receive` and 1.7.10 `GuiBridge.receive` (previously dropped by an early `if (!context.isClientSide()) return;`), triggering `menu.sendAllDataToRemote()` and `legacy.detectAndSendChanges()` once the client adopts a manually opened container.
  - Synchronized `stateId` in `LegacyMenu1122.initializeContents` so subsequent clicks stay in sync with the server menu.
- Fixed 1.12.2 powered furnaces (such as IC2 Electric Furnace) only smelting IC2 and vanilla items and failing to smelt 1.7.10 mod ores (e.g. HBM's Nuclear Tech Mod) or modern mod items:
  - Added modern `RecipeManager` (`RecipeType.SMELTING`) fallback lookup (with per-manager cache and client/server support) and 1.7.10 `FurnaceRecipes` cross-version mirroring to `legacyconnector.v1_12_2.net.minecraft.item.crafting.FurnaceRecipes` (`getSmeltingResult`, `getSmeltingExperience`, and `getSmeltingList`).

### 日本語
- ATM9 実践テストで発生していた `ScalableCatsForce-3.3.1-build-0-with-library.jar` の 1.12.2 誤分類（`mods/1.12.2/` への自動移動による読み込みエラー）を修正：
  - `LegacyJarInspector` に `isModernForgeServiceOrLibrary` 判定を追加し、`META-INF/MANIFEST.MF` の `FMLModType`（`LANGPROVIDER`、`GAMELIBRARY`、`LIBRARY` 等）または `META-INF/services/net.minecraftforge.forgespi.*` / `cpw.mods.modlauncher.*` / `net.neoforged.*` を持つ現代 Forge 1.20.1 ライブラリ・言語プロバイダ JAR をレガシー MOD として誤判定しないようにしました。
- IC2（1.12.2）の機械が Jade で `IC2.te`、深層 IC2 鉱石が `深層IC2.resource` 等と表示される再発不具合を修正：
  - `LegacyConnectorJadePlugin` にてすべての 1.12.2（`Legacy1122Block`）および 1.7.10（`LegacyBlockAdapter`）ブロックを Jade の `registration.usePickedResult(block)` へ登録し、Jade の `ObjectNameProvider` がブロック単体の共通キーではなく `getPickedResult()`（`getCloneItemStack` → `getPickBlock` / `TwinOreItem1122`）から機械別・鉱石別の正しいローカライズ名を取得するようにしました。
- IC2（1.12.2）機械のクライアント同期失敗（加工完了後に UI を開いても完了しておらず、成果物欄をクリックするか 2 回目以降の加工完了時に初めて素材消費と成果物が同期される問題）を修正：
  - `GuiBridge1122.receive`（および 1.7.10 の `GuiBridge.receive`）でサーバー宛の `"resync"` パケットが `if (!context.isClientSide()) return;` により破棄されていた不具合を修正し、手動オープンコンテナの採用後にサーバーから `menu.sendAllDataToRemote()` および `legacy.detectAndSendChanges()` で最新スロットと進捗を確実に再送するようにしました。
  - `LegacyMenu1122.initializeContents` で `stateId` も同期するよう補強し、以降のクリック操作での不整合も防止しました。
- IC2（1.12.2）の電気炉等でバニラおよび IC2 アイテムしか精錬できず、1.7.10 本家 HBM の鉱石や他 MOD のアイテムが精錬できなかった問題を修正：
  - 1.12.2 の `FurnaceRecipes`（`getSmeltingResult`・`getSmeltingExperience`・`getSmeltingList`）に、現行 `RecipeManager`（`RecipeType.SMELTING`）へのフォールバック検索（サーバー・クライアント両対応キャッシュ付き）および 1.7.10 `FurnaceRecipes` からのクロスバージョン取り込みを追加しました。

## 1.0.0-rc18

### English
- Improved compatibility with large Forge 1.20.1 modpacks (such as All The Mods 9) and client/server optimization mods (**Embeddium**, **Oculus**, **Radium Reforged / Radium Re-Reforged**, **Chloride / Embeddium++**, **Collections Of Optimizations**, **FastChunkGen**, **HE: HariEntity**, **ModernFix**, **EntityCulling**):
  - **Embeddium, Oculus & Chloride Rendering Compatibility:**
    - Implemented Forge 1.20.1 `IForgeBlockEntity.getRenderBoundingBox()` directly on `LegacyBlockEntity` (1.7.10) and `Legacy1122BlockEntity` (1.12.2), mapping unbounded legacy `TileEntity.getRenderBoundingBox()` boxes to `INFINITE_EXTENT_AABB` so multiblock TESRs are not prematurely culled by vanilla, Embeddium, or Chloride's BlockEntity culler.
    - Unified entity culling opt-out (`CullingMods` -> `entity.noCulling = true`) across both 1.7.10 `LegacyEntityRenderer` and 1.12.2 `LegacyEntityRenderer1122`, adding `chloride`, `embeddiumplusplus`, `rubidium`, `xenon`, and `collections_of_optimizations`.
    - Added Forge 1.20.1 package support for Embeddium (`me.jellysquid.mods.sodium.*` in `SodiumSecondView`, `SodiumExpFogMixin`, `EmbeddiumMeshingHeldFluidMixin`, `EmbeddiumSliceHeldFluidMixin`, and `ClientChunkCacheFarChunksMixin`) and Oculus 1.6.x/1.7.x (`net.coderbot.*` fallback resolution in `IrisState` and `IrisExpFogMixin`).
    - Isolated off-render-thread `Tessellator` instances (1.7.10 & 1.12.2) via `RenderSystem.isOnRenderThreadOrInit()` so Embeddium's parallel chunk-meshing workers never race with the render thread's `BufferBuilder`.
  - **HariEntity, FastChunkGen & Radium Multithreading Hardening:**
    - Added `LegacyOffThread` to serialize off-thread legacy entity callbacks (`EntityHost1122`, `MobHost1122`, `ProjectileHost1122`, `LegacyEntityHost`, `LegacyMobHost`, `LegacyProjectileHost`) and off-thread legacy event dispatches (`ReflectiveEventBus`) per legacy mod via `LegacyModLocks` with zero overhead on normal main-thread ticks.
    - Updated `LegacyLevelRandom` to route off-thread `ServerLevel.random` draws to thread-local `RandomSource`s during `LegacyOffThread` scopes and when async multithreading mods (`harimt`, `async`, `fastchunkgen`, `c2me`, `dimthread`) are active, preventing `ThreadingDetector` server crashes.
    - Hardened `EntityBridge` (1.7.10) and `EntityBridge1122` (1.12.2) with 64-way striped `ReentrantLock`s and re-entrancy guards so concurrent worker threads never observe half-initialized entity views or duplicate view construction; isolated off-thread `LoadController` active mod containers and confined `RenderShift1122.inWorldLast()` to the client render thread.
    - Made `FarChunkSets` (read off-thread via `ChunkMap.getPlayers`), `ViewSweeper`, `TileViews1122`, and `LegacyTextureFilters` thread-safe.
  - **Mixin Conflict-Proofing & ATM9 Modpack Loader Hardening:**
    - Converted all `@Redirect` injectors in `legacyconnector.mixins.json` (`LightTextureBrightnessHookMixin`, `LegacyInsetFaceLightMixin`, `OreFeatureEmulationMixin`, `ScatteredOreFeatureEmulationMixin`, `TutorialLegacyStep1122Mixin`, `WeatherCommandOwnWeatherMixin`) and compat redirects (`ThermalDuctSubtypeMixin`, `ZenNativeWrapperCasterMixin`) to composable MixinExtras `@WrapOperation(..., require = 0)`.
    - Applied `priority = 1500` and `require = 0` across optimization-targeted Mixins (`ServerChunkCache`, `ChunkMap`, `ClientChunkCache`, `CreativeTagSearch`, `IdSearchTree`, `ReloadableResourceManager`, `MultiNoiseBiomeSource`, `ServerLevel`, `LevelChunk`, `ChunkAccess`, `LivingEntity`, `Entity`, `Player`, `AbstractContainerMenu`, `RecipeManager`, `SoundEngine`, etc.) so `@Overwrite`s by FastChunkGen, ModernFix, Radium, Chloride, or Embeddium apply cleanly without startup crashes, and removed duplicate entries in `legacyconnector.mixins.json`.
    - Hardened `LegacyJarInspector` (`pinsModernForge1201`, `isJavaFmlToml`, and skipping `META-INF/versions/` multi-release classes) so native 1.20.1 modpack jars (including KotlinForForge / lowcodefml mods and multi-release dependencies) are never misclassified as legacy jars.

### 日本語
- 大規模 1.20.1 Forge モッドパック（All The Mods 9 等）および各種最適化 MOD（**Embeddium**、**Oculus**、**Radium Reforged / Radium Re-Reforged**、**Chloride / Embeddium++**、**Collections Of Optimizations**、**FastChunkGen**、**HE: HariEntity**、**ModernFix**、**EntityCulling**）との互換性を大幅に強化：
  - **Embeddium・Oculus・Chloride 描画互換性強化:**
    - Forge 1.20.1 の `IForgeBlockEntity.getRenderBoundingBox()` を `LegacyBlockEntity`（1.7.10）および `Legacy1122BlockEntity`（1.12.2）に直接実装し、無限範囲ボックスを `INFINITE_EXTENT_AABB` へ変換することで、バニラ・Embeddium・Chloride の BlockEntity カリングによるマルチブロック TESR の描画欠けを解消しました。
    - 1.7.10 の `LegacyEntityRenderer` と 1.12.2 の `LegacyEntityRenderer1122` の双方で `CullingMods`（`chloride`、`embeddiumplusplus`、`rubidium`、`xenon`、`collections_of_optimizations` を追加）による `entity.noCulling = true` 保護を共通化し、ヒットボックスより大きいレガシーエンティティのカリング消失を防止しました。
    - Forge 1.20.1 上の Embeddium パッケージ（`me.jellysquid.mods.sodium.*`：`SodiumSecondView`、`SodiumExpFogMixin`、`EmbeddiumMeshingHeldFluidMixin`、`EmbeddiumSliceHeldFluidMixin`、`ClientChunkCacheFarChunksMixin`）および Oculus 1.6.x/1.7.x パッケージ（`net.coderbot.*`：`IrisState`、`IrisExpFogMixin`）の両系統に対応しました。
    - 1.7.10／1.12.2 の `Tessellator` で `RenderSystem.isOnRenderThreadOrInit()` により非レンダースレッド（Embeddium の並列チャンクビルドワーカー等）へスレッド固有インスタンスを自動割り当てし、`BufferBuilder` の競合クラッシュを防止しました。
  - **HariEntity・FastChunkGen・Radium マルチスレッド並行安全化:**
    - `LegacyOffThread` を新設し、メインサーバースレッドではオーバーヘッドゼロを維持したまま、HariEntity 等のワーカースレッド上でレガシーエンティティの `tick` / `aiStep`（`EntityHost1122`、`MobHost1122`、`ProjectileHost1122`、`LegacyEntityHost`、`LegacyMobHost`、`LegacyProjectileHost`）やイベント配信（`ReflectiveEventBus`）が実行された際に、同一レガシー MOD 内のみ `LegacyModLocks` で安全に直列化（異なる MOD や現代エンティティは並列実行を維持）する仕組みを導入しました。
    - `LegacyLevelRandom` を拡張し、`LegacyOffThread` スコープ内および非同期マルチスレッド MOD（`harimt`、`async`、`fastchunkgen`、`c2me`、`dimthread`）導入時のオフスレッド `ServerLevel.random` アクセスをスレッドローカル乱数へ振り分け、`ThreadingDetector` によるサーバークラッシュを防止しました。
    - `EntityBridge`（1.7.10）および `EntityBridge1122`（1.12.2）に 64 分割ストライプ `ReentrantLock` と再入保護を導入して並列ワーカー間での未初期化ビュー参照・重複生成を防止したほか、オフスレッド時の `LoadController` アクティブコンテナ分離、`RenderShift1122.inWorldLast()` のレンダースレッド限定化、`FarChunkSets`（`ChunkMap.getPlayers` 経由の非同期参照）・`ViewSweeper`・`TileViews1122`・`LegacyTextureFilters` のスレッドセーフ化を実施しました。
  - **Mixin 競合耐性強化と ATM9 ローダー保護:**
    - `legacyconnector.mixins.json` 内の全 `@Redirect`（`LightTextureBrightnessHookMixin`、`LegacyInsetFaceLightMixin`、`OreFeatureEmulationMixin`、`ScatteredOreFeatureEmulationMixin`、`TutorialLegacyStep1122Mixin`、`WeatherCommandOwnWeatherMixin`）および互換 Mixin（`ThermalDuctSubtypeMixin`、`ZenNativeWrapperCasterMixin`）を競合しない MixinExtras `@WrapOperation(..., require = 0)` に移行しました。
    - FastChunkGen・ModernFix・Radium・Chloride・Embeddium 等が `@Overwrite` や改変を行う主要クラス向けの Mixin に `priority = 1500` および `require = 0` を設定して起動時の Mixin 競合クラッシュを防止し、`legacyconnector.mixins.json` の重複エントリを整理しました。
    - `LegacyJarInspector` に `pinsModernForge1201`・`isJavaFmlToml` 判定および `META-INF/versions/`（Multi-Release Java 21+ クラス）除外を追加し、ATM9 等の現代 1.20.1 MOD（KotlinForForge 製 MOD 等を含む）がレガシー MOD と誤判定されないよう保護を強化しました。

## 1.0.0-rc17

### English
- Fixed transient wrong-texture / cutout corruption on legacy entities (e.g. Scape and Run: Parasites Beckon stages and other SRP mobs) occurring ~5–15 seconds after joining a world during the post-join data pack reload:
  - `GeneratedPack.building()` previously used a process-wide `AtomicInteger` incremented for both `SERVER_DATA` and `CLIENT_RESOURCES` pack builds. When the server thread rebuilt data packs after world join (e.g. due to recipe changes), the client render thread saw `GeneratedPack.building() == true` and silently skipped every legacy `TextureManager.bindTexture` / `RenderContext.bindTexture` call for the duration of the build, causing entities (and emissive layers such as `LayerGlowing`) to draw with whatever stale texture remained bound.
  - Scoped `GeneratedPack.building()` to a per-thread `ThreadLocal<Integer>` and limited it strictly to `PackType.CLIENT_RESOURCES` builds (and `whileBuilding` for early `TextureStitchEvent.Pre`), so background server/worker data pack reloads never interfere with client entity texture binding.

### 日本語
- ワールドログインから数秒〜十数秒後に発生するデータパック再読み込みのタイミングで、レガシーエンティティ（Scape and Run: Parasites のベコン各ステージを含む全 SRP モデル等）に別テクスチャが誤適用・透過抜けするレンダリングエラーを修正：
  - `GeneratedPack.building()` が全スレッド共有の `AtomicInteger` で管理され、かつ `PackType.SERVER_DATA` の構築時にもインクリメントされていたため、ワールドログイン直後のレシピ変更等によるサーバー側データパック再構築中にクライアントのレンダー側でも `GeneratedPack.building() == true` と判定され、その間すべてのレガシー `TextureManager.bindTexture` / `RenderContext.bindTexture` 呼び出しが無視されていました（その結果、直前にバインドされていた無関係なテクスチャが本体および発光レイヤー `LayerGlowing` に貼り付いていました）。
  - `GeneratedPack.building()` をスレッド固有の `ThreadLocal<Integer>` に変更し、さらに `PackType.CLIENT_RESOURCES` 構築時（および `whileBuilding` による `TextureStitchEvent.Pre` 実行時）のみ有効になるよう限定することで、サーバースレッドやワーカースレッドでのデータパック再構築がクライアントのテクスチャバインドを阻害しないよう修正しました。

## 1.0.0-rc16

### English
- Broad cross-version compatibility refactoring for 1.7.10 and 1.12.2 mods on Forge 1.20.1:
  - **Capabilities, Inventories & Energy Interop (RF/FE only):**
    - Wired 1.12.2 item capabilities (`ItemCapabilities1122` and `EnergyBridge1122`) into `CapabilityRules`, fixing `ItemCapabilities1122` fluid-item detection (`FLUID_HANDLER_ITEM_CAPABILITY`) and clamping item energy transfer amounts across both 1.7.10 and 1.12.2.
    - Removed `Legacy1122BlockEntity`'s direct `getCapability` short-circuit that previously bypassed addon capability rules and prevented 1.12.2 CoFH RF (`IEnergyReceiver`/`IEnergyProvider`) tiles from exposing `ForgeCapabilities.ENERGY`.
    - Added `SidedInvWrapper` / `InvWrapper` fallbacks in `BuiltinAdapters.items1122` (with null-safe `getSlotsForFace`) so 1.12.2 tiles implementing `ISidedInventory` or `IInventory` directly on `TileEntity` work with modern hoppers and pipes.
    - Restricted built-in `ForgeCapabilities.ENERGY` (FE) interop strictly to Redstone Flux (RF) and 1.12.2 Forge Energy, removing the built-in IC2 EU / BuildCraft MJ bridge (`ForeignEnergy1710`) so proprietary energy systems remain the responsibility of dedicated addons via `LegacyCapabilities`.
    - Removed `ModernEnergy1122`'s static `BlockEntityType` capability cache so stateful modern machines are probed dynamically, implemented CoFH RF interfaces on `TileViews1122.ItemsTile` and `InventoryView`, and prevented 1.7.10 sideless RF probes from passing `ForgeDirection.UNKNOWN` (`ordinal 6`) to 6-element side arrays.
  - **SRG Reflection, Lifecycle & 1.20.1 Schemas:**
    - Migrated remaining vanilla reflection in `LegacyShadows`, `LegacyHorizon` (now also covering 1.12.2 mod dimensions), `ProblemsClient`, `EntityAIEatGrass` (1.7.10 & 1.12.2), and `NativeGoals1122` to `SrgReflect` for production SRG environments.
    - Fixed 1.12.2 `ReflectionHelper.findMethod` and `ObfuscationReflectionHelper` (`findMethod`, `remapFieldNames`, `remapMethodName`, and static phantom field reads) to resolve SRG names (`func_*`, `field_*`) to MCP shim names at runtime, and implemented `remapFieldNames` in 1.7.10 `ObfuscationReflectionHelper`.
    - Updated `AdvancementConverter1122` from 1.21 schemas to authentic Minecraft 1.20.1 advancement JSON (`biome`, `any_of` expansion for multi-structure `structure` predicates, top-level `durability` and `enchantments`).
    - Hardened `LegacyLifecycle.onRegister` to compute the true final Forge registry dynamically, skip unfreezing when no legacy mods are present, and guarantee re-freezing inside `try/finally`; wired `FaintCutout.register`, `LegacyLevelRandom.install`, and `Hosts1122.registerFallbacks`; tightened `mods.toml` version ranges to Minecraft `1.20.1` (`[1.20.1,1.20.2)` / Forge `[47,48)`).
  - **World Generation & 1.7.10 Entity/AI Parity:**
    - Updated 1.7.10 `WorldGenBridge` and `DeepLayer1710` to wrap the live `ServerLevel` while routing off-thread chunk access through `World.mcc$enterRegion` and `LegacyFeatureGuard` (matching 1.12.2), preventing 1.7.10 mods from caching dead `WorldGenRegion` wrappers.
    - Initialized `lookHelper`, `moveHelper`, `jumpHelper`, `senses`, and `navigator` on 1.7.10 vanilla mob views (`EntityLiving(LivingEntity)`), enabled reflective `tasks`/`targetTasks` replacement via `FieldSync`, and upgraded 1.7.10 `EntityAITasks` with lazy native goal exposure, `GoalSelector` removal sync, and per-task exception isolation.

### 日本語
- Minecraft 1.20.1 (Forge) 上で動作可能な 1.7.10 および 1.12.2 MOD を増やすための包括的リファクタリングを実施：
  - **キャパビリティ・インベントリ・エネルギー連携（RF/FE 互換のみ）:**
    - 未接続だった 1.12.2 アイテムキャパビリティ（`ItemCapabilities1122`・`EnergyBridge1122`）を `CapabilityRules` に接続し、`FLUID_HANDLER_ITEM_CAPABILITY` 流体容器アイテムの認識修正および 1.7.10／1.12.2 双方向のエネルギー転送量クランプを徹底しました。
    - `Legacy1122BlockEntity` の `getCapability` 直書きオーバーライド（アドオンルールや 1.12.2 CoFH RF タイルの `ForgeCapabilities.ENERGY` 公開を阻害していた問題）を撤去し、`CapabilityRules` へ一元化しました。
    - `TileEntityLockable` を継承せず `TileEntity` に直接 `ISidedInventory` / `IInventory` を実装する 1.12.2 機械類が現代のホッパーやパイプと連携できるよう `BuiltinAdapters.items1122` に `SidedInvWrapper` / `InvWrapper` フォールバック（`getSlotsForFace` の `null` 安全化を含む）を追加しました。
    - 本体のビルトイン `ForgeCapabilities.ENERGY`（FE）互換を Redstone Flux（RF）および 1.12.2 Forge Energy のみに限定し、固有エネルギーである IC2 EU / BuildCraft MJ の自動変換（`ForeignEnergy1710`）を撤去しました（固有エネルギーの接続は専用アドオン側で `LegacyCapabilities` を通じて行う設計に統一）。
    - `ModernEnergy1122` の `BlockEntityType` 単位キャッシュ廃止、`TileViews1122`（`ItemsTile` / `InventoryView`）への CoFH RF インターフェース実装、および 1.7.10 `EnergyBridge` の `side == null` クエリ時に `ForgeDirection.UNKNOWN`（インデックス 6）を渡して配列外参照を起こす不具合の修正を行いました。
  - **SRG リフレクション基盤・ライフサイクル制御・1.20.1 スキーマ整合:**
    - `LegacyShadows`・`LegacyHorizon`（1.12.2 追加ディメンションの地平線暗転抑止も追加）・`ProblemsClient`・`EntityAIEatGrass`（1.7.10／1.12.2）・`NativeGoals1122` のバニラリフレクションをすべて `SrgReflect` 経由に統一し、本番 SRG 環境での失敗を解消しました。
    - 1.12.2 の `ReflectionHelper.findMethod` および `ObfuscationReflectionHelper`（`findMethod`・`remapFieldNames`・`remapMethodName`・静的仮想フィールド読み取り）、1.7.10 の `ObfuscationReflectionHelper.remapFieldNames` で実行時 SRG 名（`func_*` / `field_*`）を MCP シム名へ解決できるよう強化しました。
    - `AdvancementConverter1122` に残っていた 1.21 形式 JSON 出力を Minecraft 1.20.1 正式仕様（`biome`、`minecraft:any_of` による複数 `structure` 条件展開、トップレベル `durability`・`enchantments`）へ修正しました。
    - `LegacyLifecycle.onRegister` での真の最終レジストリ動的算出と `try/finally` 内での確実な再凍結保証、未接続だった `FaintCutout.register`・`LegacyLevelRandom.install`・`Hosts1122.registerFallbacks` の有効化、および `mods.toml` の対応バージョン範囲（Minecraft `[1.20.1,1.20.2)` / Forge `[47,48)`）の適正化を行いました。
  - **ワールド生成・1.7.10 エンティティ／AI パリティ:**
    - 1.7.10 の `WorldGenBridge` および `DeepLayer1710` で一時 `WorldGenRegion` ラッパーではなく実 `ServerLevel` の `World` を保持しつつ `World.mcc$enterRegion` と `LegacyFeatureGuard` でオフスレッド生成をルーティングするよう統一し、ワールド生成中に `World` をキャッシュする 1.7.10 MOD の誤動作を防止しました。
    - 1.7.10 のバニラモブビュー `EntityLiving(LivingEntity)` で `lookHelper`・`moveHelper`・`jumpHelper`・`senses`・`navigator` が `null` のままになっていた NPE 要因を解消し、`FieldSync` による `tasks` / `targetTasks` 差し替え追従、および `EntityAITasks` でのネイティブ `Goal` 遅延公開・削除同期・タスク単位の例外隔離を追加しました。

## 1.0.0-rc15

### English
- Eliminated the one-time single-frame client freeze when first viewing or attacking legacy mobs that spawn particles after loading (e.g. SRP Beckon / Dispatcher): `LegacyParticleSheets` previously decoded and stitched 70+ vanilla particle PNGs synchronously on the first gameplay frame a legacy particle rendered; it now prewarms all legacy particle sheets during resource/shader reload (`FixedFunctionPrograms.register`), alongside precompiling the `DefaultVertexFormat.PARTICLE` fixed-function shader.

### 日本語
- ワールドロード後に初めて SRP のベコンやディスパッチャー等を視認・攻撃した際に 1 フレームだけ大きくフリーズする（F3 グラフで 1 メモリだけ真っ赤になる）不具合を修正：`LegacyParticleSheets` が初回のレガシーパーティクル描画フレーム上で 70 枚以上のバニラパーティクル PNG を同期読み込み・合成していた処理を、リソース／シェーダーロード時（`FixedFunctionPrograms.register`）に事前生成するよう変更し、あわせて `DefaultVertexFormat.PARTICLE` シェーダーも事前コンパイルするようにしました。

## 1.0.0-rc14

### English
- Fixed JEI `TippedArrowRecipe` failing with `ResourceLocationException` when a 1.12.2 mod registers a `PotionType` whose `baseName` contains `:` (e.g. SRP's `srparasites:coth`): `PotionType.registerModern` now sanitizes `baseName` for modern `ResourceLocation` paths while registering `LegacyLang` aliases back to the original 1.12.2 potion keys.
- Avoided recording `GlNotes.unemulated("glTexEnv")` on emulated `GL_TEXTURE_ENV_COLOR` / `GL_MODULATE` calls in `GlStateManager`, removing redundant degraded-log overhead during SRP entity rendering.

### 日本語
- `baseName` に `:` を含む 1.12.2 の `PotionType`（SRP の `srparasites:coth` 等）が原因で JEI の `TippedArrowRecipe` 登録時に `ResourceLocationException` が発生する不具合を修正：`PotionType.registerModern` で現代 `Potion` 用の名前を `ResourceLocation` パス安全な形式へ正規化しつつ、`LegacyLang.alias` で元の 1.12.2 翻訳キーへマッピングするようにしました。
- `GlStateManager` でエミュレート済みの `GL_TEXTURE_ENV_COLOR` / `GL_MODULATE` 呼び出しが `GlNotes.unemulated("glTexEnv")` に重複記録されないよう修正し、SRP エンティティ描画時の無駄なオーバーヘッドを削減しました。

## 1.0.0-rc13

### English
- Fixed boss bar gauges turning completely invisible (showing only the boss name, e.g. SRP's Stage IV Beckon): in Minecraft 1.20.1, vanilla still ships `minecraft:textures/gui/bars.png` natively (split into GUI sprites in 1.20.2), and `LegacyBossBarSheet.ensure()` was overwriting it with a blank transparent `DynamicTexture`. Made `LegacyBossBarSheet.ensure()` a no-op on 1.20.1.
- Fixed 1.12.2 `BossInfoServer.removePlayer` failing to remove a player from the modern `ServerBossEvent` when a different `EntityPlayerMP` view instance was passed, and fixed `BossStatusBar` to resolve `BossHealthOverlay.events` via `SrgReflect.field` in SRG-obfuscated production environments.

### 日本語
- ボスバーの名前（「ステージ4ベコン」等）だけが表示されゲージが完全に消える不具合を修正：Minecraft 1.20.1 では `minecraft:textures/gui/bars.png` がバニラにそのまま存在する（1.20.2 でスプライト分割）にもかかわらず、`LegacyBossBarSheet.ensure()` が存在しない 1.20.2+ スプライトから空の透明 `DynamicTexture` を合成してバニラテクスチャを上書きしていたため、1.20.1 では no-op に修正しました。
- 1.12.2 の `BossInfoServer.removePlayer` で別の `EntityPlayerMP` ビューインスタンスが渡された場合に現代の `ServerBossEvent` からプレイヤーが解除されない不具合を修正し、`BossStatusBar` でも `BossHealthOverlay.events` を `SrgReflect.field` 経由で本番 SRG 環境対応にしました。

## 1.0.0-rc12

### English
- Fixed Scape and Run: Parasites (1.12.2) adaptation damage-flash colours always showing vanilla red: `GlStateManager.glTexEnv(GL_TEXTURE_ENV, GL_TEXTURE_ENV_COLOR, FloatBuffer)` now forwards custom non-red tint colours (such as SRP's adaptation stage flashes in `RenderLivingBase.setBrightness` overrides) to `RenderContext.beginTexEnvTint`, suppressing the modern red hurt overlay row (`OverlayTexture.WHITE_OVERLAY_V`) so the custom colour renders cleanly and resets on `GL_MODULATE` / `unsetBrightness` / frame end.
- Fixed 1.12.2 `CooldownTracker` (used by SRP high-tier parasites' item-sealing ability) missing flattened modern item variants such as Enchanted Golden Apples (`Items.GOLDEN_APPLE` meta 1): `ItemBridge1122.allModern` now enumerates all modern items split from a legacy item, and `CooldownTracker.setCooldown` / `removeCooldown` / `getCooldown` operate across all of them.

### 日本語
- Scape and Run: Parasites (1.12.2) の適応能力持ちモブの被ダメージ色が常にバニラの赤色になる不具合を修正：`GlStateManager.glTexEnv(GL_TEXTURE_ENV, GL_TEXTURE_ENV_COLOR, FloatBuffer)` で赤以外のカスタム色（`RenderLivingBase.setBrightness` オーバーライドによる適応段階ごとの色等）を `RenderContext.beginTexEnvTint` へ渡し、現代側の赤ダメージオーバーレイ行を抑制してカスタム色を正しく描画・終了時にリセットするよう修正しました。
- SRP 上位寄生虫のアイテム封印能力（`CooldownTracker`）でエンチャントされた金のリンゴ等が封印されない不具合を修正：`ItemBridge1122.allModern` で 1.12.2 の 1 アイテムから現代で分割された全アイテム（例：`golden_apple` と `enchanted_golden_apple`）を取得し、`CooldownTracker` の `setCooldown` / `removeCooldown` / `getCooldown` を全バリアントへ適用するよう修正しました。

## 1.0.0-rc11

### English
- Fixed 1.12.2 vanilla AI goal exposure and replacement (including Epic Siege Mod's zombie attack/pillaring/digging, creeper breaching, skeleton ranged attack, and target acquisition):
  - `NativeGoals1122` now resolves SRG-obfuscated field names (`f_26048_`, `f_26049_`, `f_26136_`, `f_26131_`, etc.) in production Forge 1.20.1 instead of only MCP names.
  - Exposed additional modern vanilla goals (`ZombieAttackGoal`, `MeleeAttackGoal`, `SwellGoal`, `RangedBowAttackGoal`, `RangedAttackGoal`, `FloatGoal`, `RandomStrollGoal`) as their 1.12.2 counterparts (`EntityAIZombieAttack`, `EntityAIAttackMelee`, `EntityAICreeperSwell`, `EntityAIAttackRangedBow`, `EntityAIAttackRanged`, `EntityAISwimming`, `EntityAIWander`) so mod `ITaskModifier`s can replace them cleanly.
  - Made `EntityLiving.tasks` and `EntityLiving.targetTasks` non-final so reflective replacement reliably updates the field and triggers `FieldSync` without stale JIT-cached final reads.

### 日本語
- Epic Siege Mod 等の 1.12.2 MOD によるバニラモブ AI の置換・追加（ゾンビの攻撃／ブロック設置・破壊、クリーパーの壁破壊、スケルトン遠距離射撃、ターゲット感知等）が本番環境で正しく機能しない不具合を修正：
  - `NativeGoals1122` が本番 SRG 環境（`f_26048_` 等）のフィールド名を解決できるように修正しました。
  - `ZombieAttackGoal`・`MeleeAttackGoal`・`SwellGoal`・`RangedBowAttackGoal`・`RangedAttackGoal`・`FloatGoal`・`RandomStrollGoal` を 1.12.2 の対応 AI タスククラスとして公開し、MOD 側の AI 置換処理（`ModifierZombieAttack`・`ModifierCreeperSwell` 等）が正しく適用されるようにしました。
  - `EntityLiving.tasks` / `targetTasks` から `final` 修飾子を外し、リフレクションによる差し替え後に JIT キャッシュされた古い参照が残らないようにしました。

## 1.0.0-rc10

### English
- Fixed IC2 (1.12.2) ore and block names showing raw keys (e.g. `ic2.resource.*`) in Jade and modern tooltips: `Locale.mcc$translationTable` now locates `ClientLanguage`'s storage map in SRG-obfuscated production environments (`f_118910_` / `Map` field lookup), and `LegacyLang.lookup` now consults 1.12.2 runtime-injected translation tables (`LanguageMap.languageList` and `I18n.i18nLocale`, including `.name`-stripped keys for IC2's `lang_ic2/*.properties`).
- Fixed 1.12.2 mob AI task additions/replacements failing to activate on vanilla mobs when mods reflectively replace `EntityLiving.tasks` / `EntityLiving.targetTasks` (such as Epic Siege Mod's `EntityAITasksProxy` for pillaring, digging, griefing, etc.): `EntityLiving` now implements `ReflectionCompat.FieldSync` and reconciles/binds replaced `EntityAITasks` instances to the modern `GoalSelector` (`EntityAITasks.mcc$adoptReplacement`).
- Fixed 1.12.2 mod potion tooltips (such as Scape and Run: Parasites debuff potions) showing raw internal keys: `PotionType.registerModern` now passes `baseName` to the modern `Potion` constructor, and `LegacyLang.lookup` resolves `item.minecraft.{potion,splash_potion,lingering_potion,tipped_arrow}.effect.*` keys against 1.12.2's `{potion,splash_potion,lingering_potion,tipped_arrow}.effect.*` entries.

### 日本語
- IC2 (1.12.2) の鉱石やブロック名が Jade やツールチップ上で内部キー（`ic2.~~` 等）のまま表示される不具合を修正：`Locale.mcc$translationTable` が本番 SRG 環境（`f_118910_` / `Map` フィールド探索）でも `ClientLanguage` の実テーブルを取得できるようにし、`LegacyLang.lookup` で 1.12.2 のランタイム注入翻訳テーブル（`LanguageMap.languageList` および `I18n.i18nLocale`、IC2 の `lang_ic2/*.properties` 向け `.name` 省略キーを含む）を参照するよう修正しました。
- Epic Siege Mod 等の 1.12.2 MOD がリフレクションで `EntityLiving.tasks` / `targetTasks` を差し替えた（`EntityAITasksProxy` 等）場合に、ブロック設置・破壊などの追加／置換 AI が現代 1.20.1 のバニラモブで動作しない不具合を修正：`EntityLiving` に `ReflectionCompat.FieldSync` を実装し、差し替えられた `EntityAITasks` を現代の `GoalSelector` へ自動バインド・同期（`EntityAITasks.mcc$adoptReplacement`）するようにしました。
- Scape and Run: Parasites 等の 1.12.2 MOD が追加したポーション（デバフポーション等）のツールチップ名が内部名称のまま表示される不具合を修正：`PotionType.registerModern` で現代 `Potion` へ `baseName` を引き継ぐようにし、`LegacyLang.lookup` で 1.20.1 の `item.minecraft.{potion,splash_potion,lingering_potion,tipped_arrow}.effect.*` キーを 1.12.2 形式の `{potion,splash_potion,lingering_potion,tipped_arrow}.effect.*` 翻訳へフォールバック解決するよう修正しました。

## 1.0.0-rc9

### English
- Merged PR #16 (`400fee4`):
  - Merged render-update ranges queued from netty/server threads into one mark per frame (`RenderGlobal` / `ClientEvents1710`), eliminating severe client freezes during packet bursts such as HBM biome sync.
  - Flushed 1.7.10 run-time biome writes once per tick instead of once per column (`Chunk` / `EventBridge1710`).
  - Cached `CraftingStations` class bytes and container verdicts to cut zip inflations during JEI builds.
  - Cached `LegacyMods.hasFamily` answers per family.
  - Scanned nested jars inside nested jarjars (`BundledLibraries`) so bundled MixinExtras stands down when ModernFix/FerriteCore wraps MixinExtras two levels deep.
- Merged PR #17 (`3e25b9e`):
  - Memoized `CrossOreDict.shared` per family and invalidated it on `register()`, reducing JEI reload stalls.
  - Hoisted the `lvl()` world accessor in 1.7.10 `World.getBlock`, `getBlockMetadata`, `isAirBlock`, and `setBlock` to reduce per-block overhead during world generation.
  - Added per-chunk 1.7.10 world generator timing logs under `-Dlegacyconnector.genTiming` (`WorldGenBridge`).

### 日本語
- PR #16 (`400fee4`) の取り込み：
  - netty／サーバースレッドから要求されるレンダー更新範囲をフレームごとに 1 回へマージ（`RenderGlobal` / `ClientEvents1710`）し、HBM のバイオーム同期等のパケットバースト時のクライアントフリーズを解消しました。
  - 1.7.10 の実行時バイオーム書き込みを列ごとではなく tick ごとに 1 回フラッシュするように変更しました（`Chunk` / `EventBridge1710`）。
  - `CraftingStations` のクラスバイトおよびコンテナ判定結果をキャッシュし、JEI 構築時の zip 展開回数を大幅に削減しました。
  - `LegacyMods.hasFamily` の判定結果をファミリーごとにキャッシュしました。
  - 二重ネストされた jarjar 内の JAR もスキャン（`BundledLibraries`）し、ModernFix／FerriteCore 等と同梱 MixinExtras が競合しないよう調整しました。
- PR #17 (`3e25b9e`) の取り込み：
  - `CrossOreDict.shared` をファミリーごとにメモ化（`register()` 時に無効化）し、JEI リロード時の停止を軽減しました。
  - 1.7.10 の `World.getBlock` / `getBlockMetadata` / `isAirBlock` / `setBlock` で `lvl()` の取得をホイストし、ワールド生成時のブロック読み書き負荷を軽減しました。
  - `-Dlegacyconnector.genTiming` 指定時に 1.7.10 ワールドジェネレータのチャンクごと処理時間を計測・出力する機能を追加しました（`WorldGenBridge`）。

## 1.0.0-rc8

### English
- Fixed all filled IC2 fluid cells (including lava, coolant, etc.) rendering with the water cell texture: IC2's `FluidCellModel` (`MaskOverlayModel` / `MergedItemModel`) reuses `BakedQuad` instances per thread and mutates their `getVertexData()` arrays in place, which became stale under `Quads1122.toModern`'s `quad.mcc$modern` cache. `BakedQuad` now tracks when its vertex array is exposed via `getVertexData()` so mutated quads are never served from a stale modern cache.

### 日本語
- 空のセル以外のすべての IC2 流体セル（溶岩・冷却剤等を含む）が水入りセルのテクスチャで描画される不具合を修正：IC2 の `FluidCellModel`（`MaskOverlayModel` / `MergedItemModel`）がスレッドごとに同一の `BakedQuad` を使い回して `getVertexData()` の配列をインプレース書き換えしているのに対し、`Quads1122.toModern` が最初に変換した `quad.mcc$modern` をキャッシュし続けていたため、`getVertexData()` で頂点配列が外部参照されたクワッドはキャッシュを無効化・再変換するよう修正しました。

## 1.0.0-rc7

### English
- Fixed IC2 (1.12.2) fluid names inside fluid cells showing raw translation keys (e.g. `ic2.coolant`, `ic2.distilled_water`) in tooltips: `legacyconnector.v1_12_2.net.minecraftforge.fluids.Fluid.getLocalizedName` now checks 1.12.2 `I18n` tables (`client.resources.I18n` and `util.text.translation.I18n`), resolving mod-injected translations such as IC2's `lang_ic2/*.properties`.

### 日本語
- IC2 (1.12.2) のセル等に入っている IC2 由来液体のツールチップ名称が内部キー（例：`ic2.coolant`、`ic2.distilled_water`）のまま表示される不具合を修正：`legacyconnector.v1_12_2.net.minecraftforge.fluids.Fluid.getLocalizedName` で 1.12.2 の `I18n` テーブル（`client.resources.I18n` および `util.text.translation.I18n`）を参照するようにし、IC2 が独自に注入する `lang_ic2/*.properties` の翻訳が正しく表示されるようにしました。

## 1.0.0-rc6

### English
- Fixed modern vanilla blocks (such as Powder Snow dropping Powder Snow Buckets) returning wrong items when destroyed by legacy 1.12.2 explosions or `Block.getDrops` / `dropBlockAsItemWithChance`: `legacyconnector.v1_12_2.net.minecraft.block.Block.getDrops` and `mcc$drops` now delegate to 1.20.1's block loot table (`net.minecraft.world.level.block.Block.getDrops`) for modern non-legacy blocks on the server thread, and `getItemDropped` returns `Items.AIR` for `Blocks.POWDER_SNOW` as an off-thread fallback.

### 日本語
- レガシー 1.12.2 MOD の爆発（IC2 等）や `Block.getDrops` / `dropBlockAsItemWithChance` で現代バニラブロックを破壊した際に、粉雪から粉雪バケツがドロップされるなどの不具合を修正：`legacyconnector.v1_12_2.net.minecraft.block.Block` の `getDrops` および `mcc$drops` で、現代ブロックについてはサーバーメインスレッド上で 1.20.1 のルートテーブル（`net.minecraft.world.level.block.Block.getDrops`）を参照するようにし、フォールバックの `getItemDropped` でも `Blocks.POWDER_SNOW` に対して `Items.AIR` を返すようにしました。

## 1.0.0-rc5

### English
- Fixed IC2 (1.12.2) cables and machines failing to connect or transmit EU on first world startup (`Tile ... had the wrong world in grid update`): `WorldGenBridge1122` now passes the live `ServerLevel`'s `World` wrapper while routing block access through the generation region via `World.mcc$enterRegion`, so `Ic2WorldDecorator` no longer caches a temporary `WorldGenRegion` wrapper inside `WorldData` / `EnergyNetLocal`.
- Fixed IC2 (1.12.2) crop sticks rendering sideways/offset and planted crops remaining invisible: `Assets1122.blockModels` now checks registered `ICustomModelLoader`s (`loaderAccepts`) before plain JSON resolution (`modelResolves`), matching Forge 1.12.2's precedence so `Ic2ModelLoader`'s `CropModel` is used for `ic2:crop/crop` instead of the static `crop.json` placeholder rotated by `facing=down`.

### 日本語
- 初回起動時（新規ワールド生成直後）に IC2 (1.12.2) のケーブルや機械が接続・通電しない問題（`Tile ... had the wrong world in grid update`）を修正：`WorldGenBridge1122` で一時的な `WorldGenRegion` 用 `WorldServer` ではなく実ワールドの `World` ラッパーを渡し、`World.mcc$enterRegion` で生成リージョンへブロックアクセスをルーティングするように変更し、`Ic2WorldDecorator` が `WorldData` / `EnergyNetLocal` に別インスタンスをキャッシュしないようにしました。
- IC2 (1.12.2) の農業支柱モデルが横倒し・位置ズレし、植えた作物がレンダリングされない問題を修正：`Assets1122.blockModels` で JSON モデルの存在確認（`modelResolves`）より前にカスタムモデルローダーの確認（`loaderAccepts`）を行うようにし、`crop.json` が同梱されていても Forge 1.12.2 同様に `Ic2ModelLoader` の `CropModel` が優先使用されるようにしました。

## Unreleased / 未リリース

### English
- Backported updates through [Legacy Connector `7a59574d72`](https://github.com/KyleBeep/Legacy-Connector/commit/7a59574d72) for the existing 1.7.10 and 1.12.2 families. Changes include dimension travel, entity data persistence, 1.12.2 advancements and JEI recipe transfer.
- Added limits for legacy network data and a Java deserialization filter. See [CONFIG.md](CONFIG.md) for `legacy.deserializationFilter`.
- TerraBlender / legacy biomes: flat legacy biomes stay off hilly climate points, treeless PLAINS biomes no longer map to dark forest, and legacy hill variants take hilly terrain. Ported `BiomePlacementTest`; dev runs must use the deobfuscated TerraBlender jar (the production jar's mixin shadow is SRG-named and fails in official-mapped dev).
- Scape and Run: Parasites 1.12.2: client view access no longer loads client classes on dedicated servers, client respawn requests work, mod furnaces and custom inventory interaction objects open their menus, and mod `PotionType`s get modern `Potion` entries so potion advancements load.
- HBM 1.7.10: explosion exposure (`World.getBlockDensity`) is real instead of constant 1, block tooltips delegate to the block, `Mouse.next()` consumes the held LWJGL event, lightmap disable/enable reaches the renderer, and `Block.getIdFromBlock(null)` returns air id 0.
- VisibleRayGenerator / IC2 1.7.10: `World.calculateInitialSkylight` applies the time-of-day darkening; IC2 bundled EJML is merged into the translated jar.
- Performance: 1.7.10 entity persistent-data views and AI task snapshots are reused; legacy sound attenuation wrappers use weak values; legacy mixin configs carry `minVersion` 0.8; legacy surface-event scratch arrays are reused per generation thread.
- Fixed worlds whose legacy dimensions list biomes of mods that are no longer installed (for example HBM/SRP biomes in an ExtraUtilities dimension) failing to load with `WorldGenSettings: Not a map`; missing biomes are filtered from the connector's legacy biome sources.

### 日本語
- [本家 `7a59574d72`](https://github.com/KyleBeep/Legacy-Connector/commit/7a59574d72) までの更新から、既存の 1.7.10 系・1.12.2 系向けにディメンション移動、エンティティデータの保存、1.12.2 の進捗や JEI のレシピ転送などを移植しました。
- 旧 MOD の通信データにサイズ制限を設け、Java のデシリアライズにフィルターを追加しました。設定は [CONFIG.md](CONFIG.md) の `legacy.deserializationFilter` を参照してください。
- TerraBlender / 旧バイオーム: 起伏のない旧バイオームが丘陵の気候点に置かれないようにし、木のない PLAINS を dark forest に対応させず、丘陵バリアントを丘陵地形へ割り当てました。`BiomePlacementTest` を追加。開発実行では deobf 済み TerraBlender JAR が必要です（本番 JAR の Mixin shadow は SRG 名のため official マップの開発環境で失敗します）。
- Scape and Run: Parasites 1.12.2: 専用サーバーでクライアントビュー取得がクライアントクラスを読まないようにし、クライアント再スポーン要求、MOD の furnace / 独自インベントリ GUI、`PotionType` の現行 `Potion` 登録（進捗のポーション条件）を修正しました。
- HBM 1.7.10: 爆発の遮蔽計算 (`World.getBlockDensity`) を実装し、ブロックのツールチップ委譲、`Mouse.next()` のイベント消費、ライトマップの無効化/有効化、`Block.getIdFromBlock(null)` の air ID 0 を修正しました。
- VisibleRayGenerator / IC2 1.7.10: `World.calculateInitialSkylight` で時間帯の暗さを反映し、IC2 同梱の EJML を変換後 JAR に統合しました。
- パフォーマンス: 1.7.10 のエンティティ永続データビューと AI タスクスナップショットを再利用し、サウンド減衰ラッパーを弱参照値にし、旧 Mixin 設定に `minVersion` 0.8 を付与しました。旧地形イベントの作業配列も生成スレッドごとに再利用します。
- 旧ディメンションが未導入 MOD のバイオーム（例: ExtraUtilities ディメンション内の HBM/SRP バイオーム）を列挙しているワールドが `WorldGenSettings: Not a map` で開けない問題を修正しました。コネクタの旧バイオームソースからは存在しないバイオームを除外します。

## 0.6.0-forge1.20.1-0.2.9-alpha

### English
- Fixed all UI buttons turning invisible/transparent: in Minecraft 1.20.1, vanilla still ships `textures/gui/widgets.png`, `icons.png`, `toasts.png`, and `container/creative_inventory/tabs.png` natively (they were only split into GUI sprites in 1.20.2). `LegacyWidgets.ensure()`, `LegacyIcons.ensure()`, `LegacyToastSheet.ensure()`, and `LegacyCreativeTabs.ensure()` were overwriting the vanilla sheets with empty transparent `DynamicTexture`s composed from non-existent 1.20.2+ sprites. Made them no-ops on 1.20.1.
- Removed 47 conflicting 1.21-only vanilla shader/effect files under `assets/minecraft/` (which already exist natively in 1.20.1 and whose 1.21 `blur.json` broke `minecraft:shaders/post/entity_outline.json` with `FileNotFoundException: minecraft:shaders/program/blur.vsh`).
- Fixed GLSL vertex shader compilation errors (`'fog_distance' : no matching overloaded function found`) in `FixedFunctionSource` and `assets/legacyconnector/shaders/core/tinted_glint.vsh` by using Minecraft 1.20.1's 3-argument `fog_distance(ModelViewMat, Position, FogShape)`.
- Updated `ModelBakeryProgressMixin.legacyconnector$itemStep` to wrap Minecraft 1.20.1's `ModelBakery.loadTopLevel(ModelResourceLocation)` (`ordinal = 1`) instead of 1.21's `loadItemModelAndDependencies`, eliminating the unapplied-mixin warning.
- Generated a Forge 1.20.1 `pack.mcmeta` (`pack_format = 15`, `forge:server_data_pack_format = 12`) in translated legacy mod JARs via `ModMetadataGenerator.packMcmeta()`, eliminating `Missing metadata in pack mod:*` warnings and enabling Forge to load each legacy mod's resource pack properly.

### 日本語
- UIのボタンがすべて透明になるバグを修正：Minecraft 1.20.1 では `textures/gui/widgets.png`・`icons.png`・`toasts.png`・`container/creative_inventory/tabs.png` がバニラにそのまま存在する（1.20.2でスプライト分割）にもかかわらず、`LegacyWidgets`・`LegacyIcons`・`LegacyToastSheet`・`LegacyCreativeTabs` が 1.20.2+ 専用スプライトから空の透明 `DynamicTexture` を合成してバニラテクスチャを上書きしていたため、1.20.1 では何もしない（no-op）ように修正。
- `assets/minecraft/` 配下の 1.21 向けシェーダー／エフェクト資産（全47ファイル）が 1.20.1 バニラ資産と全面衝突し、`blur.json` による `minecraft:shaders/post/entity_outline.json` の読み込み失敗（`FileNotFoundException: blur.vsh`）を引き起こしていたため削除。
- `FixedFunctionSource` および `assets/legacyconnector/shaders/core/tinted_glint.vsh` の GLSL 頂点シェーダー呼び出しを、Minecraft 1.20.1 の `fog.glsl` 仕様（3引数 `fog_distance(ModelViewMat, Position, FogShape)`）に合わせて修正し、固定機能シェーダーのコンパイルエラーを解消。
- `ModelBakeryProgressMixin.legacyconnector$itemStep` のフック先を 1.21 の `loadItemModelAndDependencies` から 1.20.1 の `ModelBakery.loadTopLevel(ModelResourceLocation)`（`ordinal = 1`）へ修正し、未適用 Mixin 警告を解消。
- 変換済みレガシーMOD JAR に Forge 1.20.1 用の `pack.mcmeta`（`pack_format = 15`, `forge:server_data_pack_format = 12`）を `ModMetadataGenerator.packMcmeta()` で出力するよう修正し、`Missing metadata in pack mod:*` 警告およびレガシーMODのリソースパック未読込を解消。

## 0.6.0-forge1.20.1-0.2.8-alpha

### English
- Fixed `IllegalStateException: Can not register to a locked registry. Modder should use Forge Register methods.` during legacy mod loading (`LegacyLifecycle.onRegister` -> `LegacyRegistrar.register`): in Forge 1.20.1, `GameData.postRegisterEvents()` freezes each `ForgeRegistry` (locking its `NamespacedWrapper`) immediately after its own `RegisterEvent`, so all earlier registries (`BLOCK`, `ITEM`, `BLOCK_ENTITY_TYPE`, `ENTITY_TYPE`, etc.) were already locked when legacy mods ran inside the final `RegisterEvent`. `LegacyLifecycle.onRegister` now temporarily unfreezes all currently locked `ForgeRegistry` instances during `runLoading()` and restores their frozen state in `finally`, with matching guards in `LegacyRegistrar`.
- Fixed a `NullPointerException` in `Stacks1122.fromModern` when unboxing `CompatComponents.getLegacyMeta(stack)` for stacks without legacy metadata by using `CompatComponents.getLegacyMetaOrDefault(stack, 0)`.

### 日本語
- レガシーMODロード中（`LegacyLifecycle.onRegister` → `LegacyRegistrar.register`）に `IllegalStateException: Can not register to a locked registry. Modder should use Forge Register methods.` でクラッシュ・各MODの登録が失敗していた問題を修正：Forge 1.20.1 の `GameData.postRegisterEvents()` は各 `ForgeRegistry` ごとに `RegisterEvent` 終了直後に `freeze()`（`NamespacedWrapper.locked = true`）を行うため、最後の `RegisterEvent` 内でレガシーMODをロードする時点で先行レジストリ（`BLOCK` / `ITEM` / `BLOCK_ENTITY_TYPE` / `ENTITY_TYPE` 等）がすべてロックされていた。`LegacyLifecycle.onRegister` で `runLoading()` 実行中のみロック済みの全 `ForgeRegistry` を一時的に `unfreeze()` し、`finally` で元の `freeze()` 状態へ復元するよう修正（併せて `LegacyRegistrar` にも安全チェックを追加）。
- `Stacks1122.fromModern` で `CompatComponents.getLegacyMeta(stack)` の `null` 戻り値を `int` へアンボックスして `NullPointerException` が発生していた箇所（`ActuallyAdditions` のレシピ登録等で顕在化）を `CompatComponents.getLegacyMetaOrDefault(stack, 0)` へ修正。

## 0.6.0-forge1.20.1-0.2.7-alpha

### English
- Fixed `CameraZoomHookMixin` (`@ModifyVariable(method = "getMaxZoom", argsOnly = true)`) using 1.21's `float` parameter type instead of Minecraft 1.20.1's `double` (`Camera.getMaxZoom(double)`), which caused `InvalidImplicitDiscriminatorException` during mod construction. Audited all `@ModifyVariable(argsOnly = true)` injectors across all 477 Mixins and verified zero remaining mismatches.

### 日本語
- `CameraZoomHookMixin` の `@ModifyVariable(method = "getMaxZoom", argsOnly = true)` が Minecraft 1.21 仕様の `float` 型になっており、1.20.1 の `Camera.getMaxZoom(double)` に一致せず `InvalidImplicitDiscriminatorException` でクラッシュしていた問題を `double` 型へ修正（全477個のMixinに対する `@ModifyVariable(argsOnly = true)` の型監査でも他に不一致がないことを確認済み）。

## 0.6.0-forge1.20.1-0.2.6-alpha

### English
- Replaced the only two `@ModifyArgs` injectors in the codebase (`Am2MouseMixin` and `LegacyMouseHelperMixin` targeting `MouseHandler.turnPlayer` -> `LocalPlayer.turn(DD)V`) with MixinExtras `@WrapOperation`, avoiding Forge 1.20.1 / ModLauncher `NoClassDefFoundError: org/spongepowered/asm/synthetic/args/Args$1` on synthetic Mixin `Args` subclasses.

### 日本語
- Forge 1.20.1（ModLauncher + Mixin `0.8.5`）環境で `@ModifyArgs` が生成する合成クラス `org/spongepowered/asm/synthetic/args/Args$1` が `NoClassDefFoundError` を引き起こす問題を回避するため、コードベース内で `@ModifyArgs` を使用していた全2箇所（`Am2MouseMixin`・`LegacyMouseHelperMixin`）を MixinExtras の `@WrapOperation` へ置換。

## 0.6.0-forge1.20.1-0.2.5-alpha

### English
- Fixed `WindowTestHiddenMixin` failing to apply on SpongePowered Mixin `0.8.5` (Forge 1.20.1), which disallows `@Inject(method = "<init>", at = @At("INVOKE", ...))` inside constructors, by converting it to a MixinExtras `@WrapOperation` around `ImmediateWindowHandler.setupMinecraftWindow`. Verified zero other non-`RETURN`/`TAIL` constructor `@Inject` usages across all 477 registered Mixin classes.

### 日本語
- Forge 1.20.1 同梱の SpongePowered Mixin `0.8.5` ではコンストラクタ（`<init>`）内への `@At("INVOKE")` 指定の `@Inject` が禁止されており、`WindowTestHiddenMixin` の適用時に `InvalidInjectionException` でクラッシュしていた問題を、MixinExtras の `@WrapOperation` による `ImmediateWindowHandler.setupMinecraftWindow` ラップへ変更して修正（全477個のMixinクラスに同様の `<init>` 向け非`RETURN`/`TAIL` `@Inject` が残っていないことも確認済み）。

## 0.6.0-forge1.20.1-0.2.4-alpha

### English
- Audited all 477 registered Mixin classes against the Minecraft 1.20.1 / Forge `47.4.10` bytecode and fixed all 18 fatal 1.21-to-1.20.1 handler descriptor mismatches across 14 Mixin classes (including the startup crash in `ArmorKillLavaHookMixin` on `LivingEntity.dropAllDeathLoot(DamageSource)`):
  - `ArmorKillLavaHookMixin` (`LivingEntity.dropAllDeathLoot(DamageSource)` without `ServerLevel`)
  - `CreativeModeTabsBooksHookModern1122bMixin` (`generateEnchantmentBookTypesOnlyMaxLevel` / `generateEnchantmentBookTypesAllLevels` with `Set<EnchantmentCategory>`)
  - `EnchantmentGame1122Mixin` (instance `Enchantment.getFullname(int)` instead of 1.21 static `Holder<Enchantment>`)
  - `EnchantmentHelperGame1122Mixin` & `EnchantmentHelperLegacyHookMixin` (`getDamageProtection(Iterable<ItemStack>, DamageSource)` returning `int`, and `getAvailableEnchantmentResults(int, ItemStack, boolean)` in 1.20.1, with matching overloads in `CoremodSitesGame1122` / `CoremodSitesWorld`)
  - `MobSpawnedHookMixin`, `SkeletonSpawnedHookMixin`, `SpiderSpawnedHookMixin`, `ZombieSpawnedHookMixin` (`finalizeSpawn` with 5th `CompoundTag` parameter)
  - `BeaconEffectsHookMixin` (`BeaconBlockEntity.applyEffects` with `MobEffect` parameters wrapped to `Holder<MobEffect>`)
  - `ClientLevelHookRender1122bMixin` (`ClientLevel.addEntity(int, Entity)`)
  - `MouseTurnHookMixin` (`MouseHandler.turnPlayer()` with no arguments)
  - `LivingRenderPoseHookMixin1710` (`LivingEntityRenderer.setupRotations` with 3 float parameters)
  - `EntityFlameHookMixin` (`EntityRenderDispatcher.renderFlame` without `Quaternionf`)

### 日本語
- 登録済みの全477個のMixinクラスを Minecraft 1.20.1 / Forge `47.4.10` のバイトコードと照合し、起動時クラッシュの原因となった `ArmorKillLavaHookMixin`（`LivingEntity.dropAllDeathLoot`）を含む14クラス・18箇所の 1.21→1.20.1 ハンドラ引数・戻り値シグネチャ不一致を一括修正：
  - `ArmorKillLavaHookMixin`（`LivingEntity.dropAllDeathLoot(DamageSource)` から 1.21 の `ServerLevel` 引数を削除）
  - `CreativeModeTabsBooksHookModern1122bMixin`（`generateEnchantmentBookTypesOnlyMaxLevel` / `generateEnchantmentBookTypesAllLevels` に `Set<EnchantmentCategory>` 引数を追加）
  - `EnchantmentGame1122Mixin`（1.20.1 のインスタンスメソッド `Enchantment.getFullname(int)` へ修正）
  - `EnchantmentHelperGame1122Mixin`・`EnchantmentHelperLegacyHookMixin`（`int getDamageProtection(Iterable<ItemStack>, DamageSource)` および `getAvailableEnchantmentResults(int, ItemStack, boolean)` に適合させ、`CoremodSitesGame1122` / `CoremodSitesWorld` に対応するオーバーロードを追加）
  - `MobSpawnedHookMixin`・`SkeletonSpawnedHookMixin`・`SpiderSpawnedHookMixin`・`ZombieSpawnedHookMixin`（`finalizeSpawn` の第5引数 `CompoundTag` を追加）
  - `BeaconEffectsHookMixin`（`BeaconBlockEntity.applyEffects` の `MobEffect` 引数を受け取り `Holder<MobEffect>` へラップ）
  - `ClientLevelHookRender1122bMixin`（`ClientLevel.addEntity(int, Entity)` に修正）
  - `MouseTurnHookMixin`（`MouseHandler.turnPlayer()` の引数なしシグネチャに修正）
  - `LivingRenderPoseHookMixin1710`（`LivingEntityRenderer.setupRotations` の float 3引数シグネチャに修正）
  - `EntityFlameHookMixin`（`EntityRenderDispatcher.renderFlame` から 1.21 の `Quaternionf` 引数を削除）

## 0.6.0-forge1.20.1-0.2.3-alpha

### English
- Added `annotationProcessor 'io.github.llamalad7:mixinextras-common:0.4.1'` to `build.gradle` so MixinExtras annotations (`@WrapOperation`, `@ModifyExpressionValue`, `@WrapWithCondition`, `@ModifyReturnValue`) generate SRG refmap entries in `legacyconnector.refmap.json` (fixing `MinecraftEarlyPackProgressMixin` and all other MixinExtras injections in production Forge 1.20.1).
- Fixed 18 MixinExtras Mixin target signatures uncovered by the MixinExtras annotation processor for Minecraft 1.20.1 / Forge `47.4.10` (`VanillaSwapEffectTick1122Mixin`, `VanillaSwapState1122Mixin`, `PlayerFoodHook1710Mixin`, `PlayerGame1122Mixin`, `ClientContainerSlotHookMixin`, `PlayerRendererRender1122Mixin`, `WallConnectHookMixin`, `FenceConnectHookMixin`, `LightTextureNightVisionHookMixin`, `LivingEntityUseDurationHookMixin`, `LivingUseLengthHookMixin`, `TextureAtlasHolderLegacySpritesMixin`, `BaseSpawnerHookMixin`, `ClientLivingRenderHookMixin`, `LevelRendererHook1122r8AMixin`, `ItemEntityHook1122r8CMixin`, `ClientLanguageHookRender1122bMixin`, `FortuneLootHookMixin`, `CameraHook1122r8AMixin`).

### 日本語
- `build.gradle` に `annotationProcessor 'io.github.llamalad7:mixinextras-common:0.4.1'` を追加し、`@WrapOperation`・`@ModifyExpressionValue`・`@WrapWithCondition`・`@ModifyReturnValue` 等の MixinExtras アノテーションのSRGターゲットが `legacyconnector.refmap.json` へ正しく出力されるよう修正（`MinecraftEarlyPackProgressMixin` をはじめ本番Forge 1.20.1環境での MixinExtras 注入失敗を解消）。
- MixinExtras アノテーションプロセッサにより検出された 1.20.1 / Forge `47.4.10` 向けのターゲット不整合18件（`VanillaSwapEffectTick1122Mixin`, `VanillaSwapState1122Mixin`, `PlayerFoodHook1710Mixin`, `PlayerGame1122Mixin`, `ClientContainerSlotHookMixin`, `PlayerRendererRender1122Mixin`, `WallConnectHookMixin`, `FenceConnectHookMixin`, `LightTextureNightVisionHookMixin`, `LivingEntityUseDurationHookMixin`, `LivingUseLengthHookMixin`, `TextureAtlasHolderLegacySpritesMixin`, `BaseSpawnerHookMixin`, `ClientLivingRenderHookMixin`, `LevelRendererHook1122r8AMixin`, `ItemEntityHook1122r8CMixin`, `ClientLanguageHookRender1122bMixin`, `FortuneLootHookMixin`, `CameraHook1122r8AMixin`）を修正。

## 0.6.0-forge1.20.1-0.2.2-alpha

### English
- Added `"refmap": "legacyconnector.refmap.json"` to all three Mixin configuration files (`legacyconnector.mixins.json`, `legacyconnector.compat.mixins.json`, `legacyconnector.mixinextras.mixins.json`) so Mixin loads SRG target mappings in production Forge 1.20.1 environments.
- Bundled `MixinExtras` (`mixinextras-common:0.4.1`) via `BundledLibraries` (automatically skipped if another mod already ships `com.llamalad7.mixinextras`) and initialized `MixinExtrasBootstrap.init()` in `LegacyMixinPlugin.onLoad` so `@WrapOperation` / `@Local` injectors work on standalone Forge 1.20.1 instances.

### 日本語
- 全3種のMixin設定ファイル（`legacyconnector.mixins.json`・`legacyconnector.compat.mixins.json`・`legacyconnector.mixinextras.mixins.json`）に `"refmap": "legacyconnector.refmap.json"` を追加し、本番Forge 1.20.1環境（SRG難読化環境）でリファレンスマップが確実に読み込まれるよう修正。
- Forge 1.20.1 単体環境では同梱されない `MixinExtras`（`mixinextras-common:0.4.1`）を `BundledLibraries` 経由で自動供給するよう追加（他MODが同梱している場合は重複読み込みを自動回避）し、`LegacyMixinPlugin.onLoad` で `MixinExtrasBootstrap.init()` を初期化するよう対応。

## 0.6.0-forge1.20.1-0.2.1-alpha

### English
- Fixed a startup `NullPointerException` in `LegacyModLocator.scanMods` (and hardened `HostedKubeJSFiles`) when Forge 1.20.1 passes library/language-provider `IModFile` entries (`fmlcore`, `javafmllanguage`, `lowcodelanguage`, `mclanguage`) whose `getModFileInfo()` is `null` (which caused `ModFile.getModInfos()` to throw NPE during `ModDiscoverer.discoverMods`).

### 日本語
- Forge 1.20.1 の起動時（`ModDiscoverer.discoverMods`）に `mods.toml` を持たないライブラリ・言語プロバイダJAR（`fmlcore`・`javafmllanguage`・`lowcodelanguage`・`mclanguage` 等、`getModFileInfo() == null`）が渡された際、`LegacyModLocator.scanMods` で `ModFile.getModInfos()` 呼び出し時に `NullPointerException` が発生してクラッシュする不具合を修正（あわせて `HostedKubeJSFiles` も同様にnull安全化）。

## 0.6.0-forge1.20.1-0.2.0-alpha

### English
- **Comprehensive 1.20.1 Forge Refactoring & Production SRG Hardening**:
  - **Mixin & Access Transformer Cleanup**:
    - Removed 11 obsolete NeoForge 1.21 / out-of-scope Mixins and helpers (including `LegacyBeehiveMethodsMixin`, which previously shadowed 1.20.1's native `BeehiveBlockEntity` methods, and 1.21 `ByteBufferBuilder` / `DataComponents` workarounds).
    - Re-targeted 22 Mixins to authentic Minecraft 1.20.1 / Forge `47.4.10` classes, descriptors, and `remap = false` annotations, eliminating all Mixin Annotation Processor warnings across `legacyconnector.mixins.json`, `legacyconnector.compat.mixins.json`, and `legacyconnector.mixinextras.mixins.json`.
    - Removed invalid 1.21 constructor descriptors from `META-INF/accesstransformer.cfg` and widened `AbstractContainerScreen.renderSlot` (`m_280092_`) so 1.7.10 and 1.12.2 custom slot renderers override it directly without reflection.
  - **Thread-Safe Cached SRG Reflection (`SrgReflect`)**:
    - Added `SrgReflect` backed by `/META-INF/legacyconnector/srg-members.tsv` and `ConcurrentHashMap` caches to resolve fields and overloaded methods across both Mojang/dev and production SRG (`f_xxxxx_` / `m_xxxxx_`) runtimes.
    - Fixed 1.20.1 field/method targets in `SelfTestWatchdogGuard` (`MinecraftServer.nextTickTime` in ms), `CoremodSitesSprite` (`SpriteContents.animatedTexture`), `LegacyHosts` (`EntityType.velocityUpdateSupplier`), and `ScheduledTicks1122` (`SrgReflect.declaresMethod`).
  - **Helper Deduplication & 1.20.1 Data Pack / JSON Schema Alignment**:
    - Extracted `ModScanAnnotations` (shared between 1.7.10 and 1.12.2 `ASMDataTable`) and `ModernBlockAccess` (shared between `LegacyBlockCore` and `Legacy1122BlockCore`).
    - Normalized generated data pack directories and JSON schemas for Minecraft 1.20.1 Forge: plural tag/recipe folders (`tags/items`, `tags/blocks`, `tags/fluids`, `tags/entity_types`, `recipes`), singular Forge biome modifier directory (`forge/biome_modifier` with `forge:add_features`, `forge:remove_features`, `forge:remove_spawns`, `forge:any`), Forge recipe conditions (`"conditions"` + `"forge:false"`), `"item"` keys in recipe results and advancement icons, and Forge model loaders (`forge:obj`, `forge:composite`, `forge:fluid_container`, `forge:item/bucket`).
    - Removed broken `assets/forge/models/` NeoForge alias JSONs and replaced all remaining upstream package string literals with `dev.modding.legacyconnector`.
  - **Automated Testing**:
    - Added JUnit 5 test suites covering 1.7.10 & 1.12.2 JAR detection/translation (`Forge1201LoaderTest`) and runtime SRG reflection, annotation conversion, tag pluralization, and Forge 1.20.1 JSON helpers (`Forge1201RuntimeRefactorTest`).

### 日本語
- **Minecraft 1.20.1 Forge 全体リファクタリングおよび本番SRG環境向け堅牢化**:
  - **Mixin・Access Transformer の整理と適正化**:
    - NeoForge 1.21専用および対象外バージョンの不要なMixin・補助クラス計11ファイル（1.20.1標準の `BeehiveBlockEntity` メソッドを上書きしていた `LegacyBeehiveMethodsMixin` や 1.21 `ByteBufferBuilder` / `DataComponents` 用回避策など）を削除。
    - 22個のMixinのターゲットクラス・メソッド記述子・`remap = false` 指定を Minecraft 1.20.1 / Forge `47.4.10` の実シグネチャへ適合させ、全3種のMixin設定ファイルでMixin Annotation Processorの警告・エラーを0件に解消。
    - `META-INF/accesstransformer.cfg` から無効な1.21用コンストラクタ記述を削除し、`AbstractContainerScreen.renderSlot`（`m_280092_`）を公開化して 1.7.10 / 1.12.2 GUIのカスタムスロット描画がリフレクションなしで直接オーバーライドできるよう改善。
  - **スレッドセーフなキャッシュ付きSRG対応リフレクション基盤（`SrgReflect`）**:
    - `/META-INF/legacyconnector/srg-members.tsv` と `ConcurrentHashMap` キャッシュを用いた `SrgReflect` を新設し、開発環境（Mojang名）と本番Forge環境（SRG名 `f_xxxxx_` / `m_xxxxx_`）の双方でフィールドおよびオーバーロードメソッドを高速・安全に解決するよう統一。
    - `SelfTestWatchdogGuard`（`MinecraftServer.nextTickTime` ミリ秒対応）、`CoremodSitesSprite`（`SpriteContents.animatedTexture` 対応）、`LegacyHosts`（`EntityType.velocityUpdateSupplier` 対応）、`ScheduledTicks1122`（`SrgReflect.declaresMethod` 対応）の1.20.1固有ターゲットを修正。
  - **共通ヘルパーの重複排除と 1.20.1 データパック / JSONスキーマ整合化**:
    - 1.7.10 / 1.12.2 間で重複していた `ASMDataTable` アノテーション変換を `ModScanAnnotations` に、ブロックプロパティ・爆発半径アクセスを `ModernBlockAccess` に共通化。
    - 生成データパックのパスおよびJSON形式を Minecraft 1.20.1 Forge 仕様に統一：複数形タグ・レシピディレクトリ（`tags/items`、`tags/blocks`、`tags/fluids`、`tags/entity_types`、`recipes`）、単数形の Forge バイオーム修飾子パス（`forge/biome_modifier` および `forge:add_features` / `forge:remove_features` / `forge:remove_spawns` / `forge:any`）、Forgeレシピ条件（`"conditions"` + `"forge:false"`）、レシピ結果および進捗アイコンの `"item"` キー、Forgeモデルローダー（`forge:obj`、`forge:composite`、`forge:fluid_container`、`forge:item/bucket`）。
    - Forge 1.20.1 標準モデルを上書きしていた不要な `assets/forge/models/` リダイレクトJSONを削除し、残存していた旧パッケージ文字列参照をすべて `dev.modding.legacyconnector` へ統一。
  - **自動テストの拡充**:
    - `:loader` の 1.7.10 / 1.12.2 MOD検出・変換・メタデータ生成を検証する `Forge1201LoaderTest` およびランタイムのSRGリフレクション・タグ複数形化・レシピJSON生成を検証する `Forge1201RuntimeRefactorTest`（JUnit 5）を追加。

## 0.6.0-forge1.20.1-0.1.0-alpha

### English
- **Initial Forge 1.20.1 Port** based on upstream Legacy Connector `0.6.0` (NeoForge 1.21.1).
- Preserved the 1.7.10 (incl. 1.7.2) and 1.12.2 (incl. 1.11.2) mod discovery, bytecode translation, ASM rewriting, and resource conversion pipeline (`:loader`).
- Rebuilt the runtime host layer for **Minecraft 1.20.1 Forge 47.4.10**:
  - Ported `LegacyModLocator` (`IModLocator`) and runtime resource embedding to Forge 1.20.1 ModLauncher / JarJar-free single JAR packaging.
  - Migrated `ItemStack`, potion/brewing, enchantment, and written-book bridges from 1.21 DataComponents to 1.20.1 `CompoundTag` NBT.
  - Rebuilt block, item, fluid, entity, and worldgen host adapters for 1.20.1 Forge APIs.
  - Migrated networking from NeoForge `CustomPacketPayload` to Forge `SimpleChannel` (`legacyconnector:legacy`).
  - Migrated chunk loading to `ForgeChunkManager` and capabilities to `ForgeCapabilities` / `AttachCapabilitiesEvent`.
  - Updated Mixins and Access Transformers for 1.20.1 targets and signatures.
  - Kept all optional mod integrations (JEI, EMI, Jade, Curios, Patchouli, CraftTweaker, KubeJS, TerraBlender, Pehkui) strictly optional (`compileOnly` / `mandatory = false`).
- Added bilingual English (`en_us.json`) and Japanese (`ja_jp.json`) localization and documentation (`README.md`, `CHANGELOG.md`, `CONFIG.md`).
- Built with Java 25 toolchain emitting Java 17 compatible bytecode (`options.release = 17`).

### 日本語
- 上流 Legacy Connector `0.6.0`（NeoForge 1.21.1）をベースとした **Minecraft 1.20.1 Forge 初回移植版** を作成。
- 1.7.10（1.7.2含む）および 1.12.2（1.11.2含む）のMOD検出・バイトコード変換・ASM書き換え・リソース変換パイプライン（`:loader`）を維持・移植。
- **Minecraft 1.20.1 Forge 47.4.10** 向けにランタイムホスト層を再構築：
  - `LegacyModLocator`（`IModLocator`）および単一JARリソース埋め込み構成を Forge 1.20.1 ModLauncher 向けに移植。
  - `ItemStack`・ポーション/醸造・エンチャント・記入済みの本ブリッジを 1.21 DataComponents から 1.20.1 `CompoundTag`（NBT）方式へ移行。
  - ブロック・アイテム・液体・エンティティ・ワールド生成ホストのアダプタを 1.20.1 Forge API 向けに再構築。
  - ネットワーク層を NeoForge `CustomPacketPayload` から Forge `SimpleChannel`（`legacyconnector:legacy`）へ移行。
  - チャンクローダーを `ForgeChunkManager` へ、Capability 層を `ForgeCapabilities` / `AttachCapabilitiesEvent` へ移行。
  - Mixin および Access Transformer のターゲット・シグネチャを 1.20.1 向けに更新。
  - オプションMOD連携（JEI / EMI / Jade / Curios / Patchouli / CraftTweaker / KubeJS / TerraBlender / Pehkui）をすべて任意依存（`compileOnly` / `mandatory = false`）として構成。
- 英語（`en_us.json`）・日本語（`ja_jp.json`）のローカライズおよびドキュメント（`README.md`、`CHANGELOG.md`、`CONFIG.md`）を追加。
- Java 25 ツールチェーンでビルドしつつ、Java 17 互換バイトコード（`options.release = 17`）を出力する構成を採用。
