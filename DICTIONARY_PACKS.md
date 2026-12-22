# IMEI 词典包（Wiktionary）

按语言对下载的离线词典包，点词查义优先用词典包，其次英译中内置
ECDICT，最后用翻译引擎结合整句兜底。

## 数据源与许可证

- 数据来自 [kaikki.org](https://kaikki.org) 发布的 wiktextract 提取数据，
  即各语言版 [Wiktionary](https://www.wiktionary.org) 的结构化词条。
- Wiktionary 内容为 **CC BY-SA** 协议：再分发词典包时必须署名并以相同
  协议分享。发布词典包的 GitHub Release 说明和 App 内许可证页面需注明：
  “Dictionary data from Wiktionary via kaikki.org (wiktextract), CC BY-SA.”
- IMEI 本身为 GPL-3.0，与 CC BY-SA 数据包分开发布（Release 资产），
  不把词典数据打进 APK。

## 构建

1. 到 kaikki.org 下载对应语言版 Wiktionary 的 JSONL，例如日语词条
   （English Wiktionary 的 Japanese 词条，或日本語版 Wiktionary 提取数据）。
   注意：`translations` 里目标语言译词的覆盖率决定词典包质量；
   英文版 Wiktionary 的外语词条通常带多语言 translations，适合做
   “外语 → 中文/英文”等方向。
2. 构建：

   ```bash
   python tools/build_dictionary_pack.py \
       --source ja --target zh \
       --input kaikki-ja.jsonl --output ja-zh.db
   ```

   - 只保留有目标语言译词的词条（`--keep-untranslated` 可保留全部，
     释义退化为 glosses）。
   - 输出 SQLite：`entries(word,phonetic,pos,definition,english,rank)` +
     `forms(form,word)`，与内置 ECDICT 同结构。
3. 抽查：`sqlite3 ja-zh.db "SELECT * FROM entries LIMIT 5;"`

## 发布

App 从 GitHub Releases 下载，URL 模板固定为：

```
https://github.com/yangyuntao401/IMEI/releases/download/dict-v1/{source}-{target}.db
```

发布步骤：

1. 仓库改为公开（私有仓库的 Release 资产无法匿名下载，App 会 404）。
2. 新建 Release，tag 为 `dict-v1`，把各语言对 `.db` 作为资产上传。
3. Release 说明写明数据源与 CC BY-SA 署名（见上）。
4. 词典包更新时新建 `dict-v2` 并同步改 App 内
   `DictionaryPack.RELEASE_BASE`。

包尚未发布期间，App 内下载会失败并提示“词典包可能尚未发布”，
点词仍可用翻译引擎兜底，不影响其他功能。

## 优先语言对

1. `en-zh`：已有内置 ECDICT，无需词典包。
2. `ja-zh`、`ko-zh`：中文用户学日韩语，需求大。
3. `en-id`：印尼用户学英语（当前测试场景）。
4. `es-en`、`en-es`：西班牙语市场大。
5. 其余按用户反馈补：`fr-en`、`de-en`、`pt-en`、`ru-en`、`en-ja` 等。

注意：中文、日语、泰语等无空格语言的点词分词尚未解决，词典包只解决
“查得到释义”，分词需另行适配。
