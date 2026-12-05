use std::path::{Path, PathBuf};

use serde::Deserialize;

pub const MANIFEST_FILE: &str = "manifest.json";

/// 插件清单（manifest.json，宽松 JSON5 解析：支持 // 注释与尾逗号）。
///
/// 与宿主 InstallerManager 的字段约定保持一致（camelCase），
/// 未知字段静默忽略（向前兼容）。
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
#[allow(dead_code)] // 部分字段供校验/未来使用（解析保留完整清单）
pub struct Manifest {
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "default_version")]
    pub version: String,
    #[serde(default = "default_type")]
    pub r#type: String,
    #[serde(default = "default_entry")]
    pub entry: String,
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(default)]
    pub min_host_version: Option<String>,
    #[serde(default)]
    pub max_host_version: Option<String>,
    /// 能力声明（json5 保留原始结构；宿主是消费真相源，CLI 只做类型 × 能力合理性校验）。
    #[serde(default)]
    pub capabilities: Option<serde_json::Value>,
    /// 目标平台声明（多平台适配；缺省视为 ["android"]，与存量插件行为一致）。
    #[serde(default)]
    pub platforms: Option<Vec<String>>,
}

/// 已知平台标识（未知值仅告警不报错，为未来平台留向前兼容）。
pub const KNOWN_PLATFORMS: [&str; 5] = ["android", "ios", "windows", "macos", "linux"];

/// 缺省平台：platforms 缺省/为空时视为仅 android（存量插件零改动即可通过校验）。
pub const DEFAULT_PLATFORM: &str = "android";

fn default_version() -> String {
    "0.0.0".to_string()
}

fn default_type() -> String {
    "unknown".to_string()
}

fn default_entry() -> String {
    "main.js".to_string()
}

/// 拒绝宿主 kotlinx 解析器不支持的 json5 语法：单引号字符串、无引号对象键。
///
/// 宿主 `InstallerManager.manifestJson` 只启用 `allowComments` 与 `allowTrailingComma`
/// （当前 kotlinx-serialization-json 1.11 无 `allowSingleQuotes`/`allowUnquotedKeys`）。
/// CLI 若用完整 json5 宽松度解析，会让这类 manifest 在 build/check 通过却在安装时失败。
/// 注释与字符串内容需跳过，避免把 `// it's fine` 或字符串里的单引号误判为语法。
fn reject_json5_only_syntax(text: &str) -> Result<(), String> {
    let bytes = text.as_bytes();
    let mut i = 0usize;
    // 上一个非空白、非注释的有效字符，用于判断 `'` 是否处于“键/值起始”位置。
    let mut prev_significant: Option<u8> = None;
    while i < bytes.len() {
        match bytes[i] {
            b'/' if i + 1 < bytes.len() && bytes[i + 1] == b'/' => {
                while i < bytes.len() && bytes[i] != b'\n' {
                    i += 1;
                }
                continue;
            }
            b'/' if i + 1 < bytes.len() && bytes[i + 1] == b'*' => {
                i += 2;
                while i + 1 < bytes.len() && !(bytes[i] == b'*' && bytes[i + 1] == b'/') {
                    i += 1;
                }
                i = (i + 2).min(bytes.len());
                continue;
            }
            b'"' => {
                i += 1;
                while i < bytes.len() {
                    if bytes[i] == b'\\' {
                        i += 2;
                        continue;
                    }
                    if bytes[i] == b'"' {
                        i += 1;
                        break;
                    }
                    i += 1;
                }
                prev_significant = Some(b'"');
                continue;
            }
            b'\'' => {
                return Err("不支持单引号字符串，请改用双引号".to_string());
            }
            b if b.is_ascii_alphabetic() || b == b'_' || b == b'$' => {
                // 无引号标识符：只有紧跟 `:` 才是无引号键；否则是非法字面量，交给 json5 报错。
                let start = i;
                while i < bytes.len()
                    && (bytes[i].is_ascii_alphanumeric()
                        || matches!(bytes[i], b'_' | b'$' | b'-' | b'.'))
                {
                    i += 1;
                }
                let word = &text[start..i];
                let mut j = i;
                while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                    j += 1;
                }
                if j < bytes.len() && bytes[j] == b':' && !matches!(word, "true" | "false" | "null") {
                    return Err(format!("不支持无引号键 `{word}`，请改用双引号"));
                }
                prev_significant = Some(b'a');
                continue;
            }
            b => {
                if !b.is_ascii_whitespace() {
                    prev_significant = Some(b);
                }
                i += 1;
            }
        }
    }
    let _ = prev_significant;
    Ok(())
}

impl Manifest {
    /// manifest.json 路径（插件目录下）。
    pub fn path_in(plugin_dir: &Path) -> PathBuf {
        plugin_dir.join(MANIFEST_FILE)
    }

    /// 从插件目录读取并校验 manifest.json。
    pub fn load(plugin_dir: &Path) -> Result<Manifest, String> {
        let path = Manifest::path_in(plugin_dir);
        let text = std::fs::read_to_string(&path)
            .map_err(|e| format!("读取 {} 失败: {e}", path.display()))?;
        reject_json5_only_syntax(&text).map_err(|e| format!("manifest.json 格式不受支持: {e}"))?;
        // 宿主 InstallerManager 的 kotlinx Json 只开到 comments + trailing comma，
        // 上一步已拒绝单引号/无引号键。两侧口径一致，避免「CLI 通过、安装失败」。
        let manifest: Manifest =
            json5::from_str(&text).map_err(|e| format!("manifest.json 解析失败: {e}"))?;
        manifest.validate()?;
        Ok(manifest)
    }

    /// 校验必填字段与格式约束（与宿主 InstallerManager 的校验规则一致）。
    pub fn validate(&self) -> Result<(), String> {
        if !is_valid_plugin_id(&self.id) {
            return Err(format!(
                "非法插件 id: {}（仅允许字母/数字/下划线/连字符，点号分段，最长 64）",
                self.id
            ));
        }
        if !is_valid_entry(&self.entry) {
            return Err(format!("非法入口脚本: {}", self.entry));
        }
        // 构建产物不能覆盖清单、资源目录或伪装成源码/测试临时目录。
        if [MANIFEST_FILE, "resources", "main.ts", "main.test.ts", ".xipm-test"]
            .iter()
            .any(|name| self.entry.eq_ignore_ascii_case(name))
        {
            return Err(format!("入口脚本与保留名称冲突: {}", self.entry));
        }
        if self.version.trim().is_empty() {
            return Err("version 不能为空".to_string());
        }
        // version 参与 xipk 包文件名，必须是安全文件名成分
        if !is_valid_version(&self.version) {
            return Err(format!(
                "非法 version: {}（仅允许字母/数字/点/下划线/连字符，且不能是 . 或 ..）",
                self.version
            ));
        }
        Ok(())
    }

    /// 类型 × 能力合理性校验（规则与宿主 PluginCapabilities.validateForType 一致）：
    /// - 内建能力块与 type 错配 → errors（宿主不会消费错配块，声明只会误导）；
    /// - 横切权限的非常见组合 → warnings（运行时按声明门禁，此处仅软提示）。
    /// 返回 (errors, warnings)，文案面向插件作者。
    pub fn validate_capabilities(&self) -> (Vec<String>, Vec<String>) {
        const BUILTIN_TYPES: [&str; 5] = ["tool", "speech", "emoji", "clipboard_sync", "backup"];
        let mut errors = Vec::new();
        let mut warnings = Vec::new();
        let Some(caps) = self.capabilities.as_ref().and_then(|c| c.as_object()) else {
            return (errors, warnings);
        };
        if !BUILTIN_TYPES.contains(&self.r#type.as_str()) {
            errors.push(format!(
                "未知插件类型: {}（允许: tool/speech/emoji/clipboard_sync/backup）",
                self.r#type
            ));
            return (errors, warnings);
        }
        for key in caps.keys() {
            if BUILTIN_TYPES.contains(&key.as_str()) && key != &self.r#type {
                errors.push(format!(
                    "capabilities.{key} 与插件类型 {} 不匹配（此块仅 {key} 型插件声明），宿主不会消费该块",
                    self.r#type
                ));
            }
        }
        // 横切权限典型适用类型（软校验，与宿主 CROSS_CUTTING_TYPICAL 一致）
        const TYPICAL: [(&str, &[&str]); 3] = [
            ("clipboard_read", &["clipboard_sync", "tool"]),
            ("candidate_transform", &["tool"]),
            ("quick_send_read", &["tool"]),
        ];
        for (cap, types) in TYPICAL {
            let declared = caps.get(cap).and_then(|v| v.as_bool()).unwrap_or(false);
            if declared && !types.contains(&self.r#type.as_str()) {
                warnings.push(format!(
                    "{} 型插件声明了 capabilities.{cap}（典型用于 {} 型），请确认非误报",
                    self.r#type,
                    types.join("/")
                ));
            }
        }
        (errors, warnings)
    }

    /// 生效的平台列表：声明缺省/空白项过滤后为空时回退 [android]。
    pub fn effective_platforms(&self) -> Vec<String> {
        self.platforms
            .as_ref()
            .map(|list| {
                list.iter()
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect::<Vec<_>>()
            })
            .filter(|list| !list.is_empty())
            .unwrap_or_else(|| vec![DEFAULT_PLATFORM.to_string()])
    }

    /// 平台声明校验（软校验：仅在 xipm check 报告，不阻断 build/pack）：
    /// - 显式声明空数组 → error（无意义的声明，多半是笔误）；
    /// - 未知平台标识 / 重复项 → warning（向前兼容未来平台）。
    /// 返回 (errors, warnings)，文案面向插件作者。
    pub fn validate_platforms(&self) -> (Vec<String>, Vec<String>) {
        let mut errors = Vec::new();
        let mut warnings = Vec::new();
        let Some(list) = self.platforms.as_ref() else {
            return (errors, warnings); // 未声明：生效值回退 android，无需提示
        };
        if list.is_empty() {
            errors.push(
                "platforms 为空数组（至少声明一个平台，或缺省视为 [\"android\"]）".to_string(),
            );
            return (errors, warnings);
        }
        let effective = self.effective_platforms();
        let mut seen = std::collections::HashSet::new();
        for p in &effective {
            if !KNOWN_PLATFORMS.contains(&p.as_str()) {
                warnings.push(format!(
                    "未知平台标识: {p}（已知: {}；拼写错误会导致目标宿主无法识别）",
                    KNOWN_PLATFORMS.join("/")
                ));
            }
            if !seen.insert(p) {
                warnings.push(format!("platforms 存在重复项: {p}"));
            }
        }
        (errors, warnings)
    }
}

/// 插件 id：字母/数字/下划线/连字符，点号仅作命名空间分段（禁止空段/首尾点），最长 64。
pub fn is_valid_plugin_id(id: &str) -> bool {
    if id.is_empty() || id.len() > 64 {
        return false;
    }
    if id.starts_with('.') || id.ends_with('.') {
        return false;
    }
    id.split('.').all(|segment| {
        !segment.is_empty()
            && segment
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-')
    })
}

/// 入口脚本：与宿主一致的 ASCII 普通文件名，禁止路径穿越与目录自身。
pub fn is_valid_entry(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 128
        && name != "."
        && !name.contains("..")
        && name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
}

/// version：参与 xipk 包文件名，只允许安全文件名成分（字母/数字/点/下划线/连字符），
/// 且不能是 "." / ".."（避免路径穿越与空文件名）。
pub fn is_valid_version(version: &str) -> bool {
    !version.is_empty()
        && version.len() <= 64
        && version != "."
        && version != ".."
        && version
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plugin_id_validation() {
        assert!(is_valid_plugin_id("kaomoji"));
        assert!(is_valid_plugin_id("com.kingzcheung.xime.plugin.typing_stats"));
        assert!(is_valid_plugin_id("webdav-clipboard_sync"));
        assert!(!is_valid_plugin_id(""));
        assert!(!is_valid_plugin_id("a..b"));
        assert!(!is_valid_plugin_id(".abc"));
        assert!(!is_valid_plugin_id("abc."));
        assert!(!is_valid_plugin_id("a/b"));
        assert!(!is_valid_plugin_id(&"a".repeat(65)));
    }

    #[test]
    fn entry_validation() {
        for name in ["main.js", "custom-entry.js", "plugin", "test.js", "_entry-1.mjs"] {
            assert!(is_valid_entry(name), "应接受入口: {name:?}");
        }
        assert!(is_valid_entry(&"a".repeat(128)));
        for name in ["", ".", "..", "a..b", "libs/main.js", "libs\\main.js", "../main.js",
            "C:entry.js", "entry name.js", "entry\n.js", "入口.js", "[name].js"]
        {
            assert!(!is_valid_entry(name), "应拒绝入口: {name:?}");
        }
        assert!(!is_valid_entry(&"a".repeat(129)));
    }

    #[test]
    fn reserved_entry_names_are_rejected_case_insensitively() {
        for name in ["manifest.json", "MANIFEST.JSON", "resources", "Resources", "main.ts",
            "MAIN.TS", "main.test.ts", "MAIN.TEST.TS", ".xipm-test", ".XIPM-TEST"]
        {
            let mut manifest: Manifest = json5::from_str(r#"{ "id": "demo" }"#).unwrap();
            manifest.entry = name.to_string();
            let error = manifest.validate().expect_err("入口不能覆盖保留名称");
            assert!(error.contains("入口"), "{name}: {error}");
        }
    }

    /// M10：version 参与包文件名，校验必须拒绝路径成分。
    #[test]
    fn version_validation() {
        for bad in ["1.0.0/evil", "1.0.0\\evil", "..", ".", "../..", "1/../../x", " 1.0.0", "1.0.0\n", ""] {
            assert!(!is_valid_version(bad), "应拒绝 version: {bad:?}");
        }
        for ok in ["1.0.0", "0.0.0", "1.2.3-beta_1", "20240101"] {
            assert!(is_valid_version(ok), "应接受 version: {ok:?}");
        }
    }

    /// M10：manifest 校验阶段即拒绝路径穿越 version，错误信息要指明 version。
    #[test]
    fn parse_rejects_unsafe_version() {
        for bad in ["1.0.0/evil", "..", "../..", "1/../../x"] {
            let text = format!(r#"{{ "id": "demo", "version": "{bad}", "type": "tool" }}"#);
            let manifest: Manifest = json5::from_str(&text).unwrap();
            let err = manifest
                .validate()
                .expect_err("含路径成分的 version 必须被拒绝");
            assert!(err.contains("version"), "错误信息未指明 version: {err}");
        }
        // 正常版本号不受影响
        let manifest: Manifest =
            json5::from_str(r#"{ "id": "demo", "version": "1.2.3-beta.1" }"#).unwrap();
        manifest.validate().unwrap();
    }

    #[test]
    fn parse_manifest_with_comments_and_trailing_commas() {
        let text = r#"
            // 顶层注释
            {
              "id": "demo",
              "name": "示例",
              "version": "1.0.0",
              "entry": "main.js", // 行内注释
              /* 块注释 */
              "type": "tool",
            }
        "#;
        let manifest: Manifest = json5::from_str(text).unwrap();
        assert_eq!(manifest.id, "demo");
        assert_eq!(manifest.version, "1.0.0");
        manifest.validate().unwrap();
    }

    #[test]
    fn defaults_applied() {
        let manifest: Manifest = json5::from_str(r#"{ "id": "mini" }"#).unwrap();
        assert_eq!(manifest.entry, "main.js");
        assert_eq!(manifest.version, "0.0.0");
        assert_eq!(manifest.r#type, "unknown");
    }

    #[test]
    fn json5_only_syntax_is_rejected_before_parsing() {
        // 宿主 kotlinx 只支持注释与尾逗号：单引号串/无引号键必须在 CLI 侧就拒绝。
        assert!(reject_json5_only_syntax("{ 'id': 'demo' }").is_err());
        assert!(reject_json5_only_syntax("{ id: 'demo' }").is_err());
        assert!(reject_json5_only_syntax("{ \"id\": \"demo\" }").is_ok());
        // 注释与字符串里的单引号/冒号不能被误判。
        assert!(reject_json5_only_syntax("{ // it's fine\n \"id\": \"a:b\" }").is_ok());
        assert!(reject_json5_only_syntax("{ /* don't */ \"id\": \"demo\" }").is_ok());
        // 布尔/数字字面量不是无引号键。
        assert!(reject_json5_only_syntax("{ \"id\": \"a\", \"flag\": true }").is_ok());
    }

    #[test]
    fn unknown_fields_ignored() {
        let manifest: Manifest =
            json5::from_str(r#"{ "id": "a", "futureField": 123, "capabilities": { "events": [] } }"#)
                .unwrap();
        assert_eq!(manifest.id, "a");
    }

    #[test]
    fn capabilities_block_type_mismatch_is_error() {
        let manifest: Manifest = json5::from_str(
            r#"{ "id": "a", "type": "emoji", "capabilities": { "emoji": { "columns": 3 }, "tool": { "display": "direct" } } }"#,
        )
        .unwrap();
        let (errors, warnings) = manifest.validate_capabilities();
        assert_eq!(errors.len(), 1);
        assert!(errors[0].contains("capabilities.tool"));
        assert!(errors[0].contains("emoji"));
        assert!(warnings.is_empty());
    }

    #[test]
    fn cross_cutting_capability_unusual_type_is_warning() {
        let manifest: Manifest = json5::from_str(
            r#"{ "id": "a", "type": "emoji", "capabilities": { "emoji": {}, "clipboard_read": true } }"#,
        )
        .unwrap();
        let (errors, warnings) = manifest.validate_capabilities();
        assert!(errors.is_empty());
        assert_eq!(warnings.len(), 1);
        assert!(warnings[0].contains("clipboard_read"));
    }

    #[test]
    fn typical_capability_combinations_pass_silently() {
        // tool + clipboard_read + candidate_transform + quick_send_read：典型组合零告警
        let manifest: Manifest = json5::from_str(
            r#"{ "id": "a", "type": "tool", "capabilities": { "tool": { "display": "direct" }, "clipboard_read": true, "candidate_transform": true, "quick_send_read": true } }"#,
        )
        .unwrap();
        let (errors, warnings) = manifest.validate_capabilities();
        assert!(errors.is_empty());
        assert!(warnings.is_empty());

        // clipboard_sync + clipboard_read：典型组合零告警
        let manifest: Manifest = json5::from_str(
            r#"{ "id": "b", "type": "clipboard_sync", "capabilities": { "clipboard_sync": { "protocols": ["ximed"] }, "clipboard_read": true } }"#,
        )
        .unwrap();
        let (errors, warnings) = manifest.validate_capabilities();
        assert!(errors.is_empty());
        assert!(warnings.is_empty());
    }

    #[test]
    fn unknown_type_is_error() {
        let manifest: Manifest =
            json5::from_str(r#"{ "id": "a", "type": "widget", "capabilities": {} }"#).unwrap();
        let (errors, _) = manifest.validate_capabilities();
        assert_eq!(errors.len(), 1);
        assert!(errors[0].contains("widget"));
    }

    #[test]
    fn platforms_default_to_android_when_absent() {
        let manifest: Manifest = json5::from_str(r#"{ "id": "a" }"#).unwrap();
        assert_eq!(manifest.effective_platforms(), vec!["android"]);
        let (errors, warnings) = manifest.validate_platforms();
        assert!(errors.is_empty());
        assert!(warnings.is_empty());
    }

    #[test]
    fn platforms_known_values_pass_silently() {
        let manifest: Manifest =
            json5::from_str(r#"{ "id": "a", "platforms": ["android", "ios"] }"#).unwrap();
        assert_eq!(manifest.effective_platforms(), vec!["android", "ios"]);
        let (errors, warnings) = manifest.validate_platforms();
        assert!(errors.is_empty());
        assert!(warnings.is_empty());
    }

    #[test]
    fn platforms_empty_array_is_error() {
        let manifest: Manifest = json5::from_str(r#"{ "id": "a", "platforms": [] }"#).unwrap();
        let (errors, _) = manifest.validate_platforms();
        assert_eq!(errors.len(), 1);
        assert!(errors[0].contains("空数组"));
    }

    #[test]
    fn platforms_unknown_and_duplicate_warn() {
        let manifest: Manifest = json5::from_str(
            r#"{ "id": "a", "platforms": ["android", "android", "harmonyos"] }"#,
        )
        .unwrap();
        let (errors, warnings) = manifest.validate_platforms();
        assert!(errors.is_empty());
        assert_eq!(warnings.len(), 2);
        assert!(warnings.iter().any(|w| w.contains("harmonyos")));
        assert!(warnings.iter().any(|w| w.contains("重复")));
    }

    #[test]
    fn platforms_blank_entries_fall_back_to_android() {
        let manifest: Manifest = json5::from_str(r#"{ "id": "a", "platforms": ["  ", ""] }"#).unwrap();
        assert_eq!(manifest.effective_platforms(), vec!["android"]);
        let (errors, warnings) = manifest.validate_platforms();
        assert!(errors.is_empty());
        assert!(warnings.is_empty());
    }
}
