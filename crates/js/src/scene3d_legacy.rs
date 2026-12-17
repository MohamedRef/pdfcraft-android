//! Legacy constructs used by 3D annotation initialisers. This is separate
//! from document and form scripts. The caller limits and parses both sources.
use boa_engine::{Context, JsNativeError, JsObject, JsResult, JsString, JsValue, object::builtins::JsArray};

fn ident(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'_' | b'$')
}

/// Match only a repeated assignment to the same identifier in a two-node
/// lookup. Newer engines reject `x = a || x = b`. Preserve short circuiting.
fn alternate_lookup(s: &str) -> Option<(usize, usize)> {
    fn lookup(s: &str) -> Option<&str> {
        let rest = s.strip_prefix("scene.nodes.getByName(")?;
        let quote = rest.chars().next().filter(|c| matches!(c, '\'' | '"'))?;
        let (name, rest) = rest[1..].split_once(quote)?;
        if name.contains(['\\', '\r', '\n', '\u{2028}', '\u{2029}']) {
            return None;
        }
        rest.strip_prefix(')')
    }
    let arg = s.strip_prefix("if")?.trim_start().strip_prefix('(')?.trim_start();
    let n = arg.bytes().take_while(|&b| ident(b)).count();
    let var = arg.get(..n)?;
    if var.is_empty() || var.as_bytes()[0].is_ascii_digit() {
        return None;
    }
    let first = arg[n..].trim_start().strip_prefix('=')?.trim_start();
    let alt = lookup(first)?.trim_start().strip_prefix("||")?.trim_start();
    let second = alt.strip_prefix(var)?.trim_start().strip_prefix('=')?.trim_start();
    lookup(second)?.trim_start().strip_prefix(')')?;
    Some((s.len() - alt.len(), s.len() - second.len()))
}

/// Compatibility pass for the read-only `xml.@attribute` accessors in old
/// CAD scripts and the legacy alternate lookup. Leave quoted data alone.
pub(super) fn translate(src: &str) -> Option<String> {
    if !src.contains(".@") && !src.contains("scene.nodes.getByName(") {
        return None;
    }
    if src.starts_with("#!") {
        return None;
    }
    let b = src.as_bytes();
    let mut out = String::new();
    let (mut i, mut start) = (0, 0);
    while i < b.len() {
        match b[i] {
            q @ (b'\'' | b'"') => {
                i += 1;
                while i < b.len() {
                    let ch = b[i];
                    i += 1;
                    if ch == q {
                        break;
                    }
                    if ch == b'\\' {
                        i += 1;
                    }
                }
            }
            b'/' if b.get(i + 1) == Some(&b'/') => {
                i += src[i..].find(['\n', '\r', '\u{2028}', '\u{2029}']).unwrap_or(b.len() - i);
            }
            b'/' if b.get(i + 1) == Some(&b'*') => i += 4 + src[i + 2..].find("*/")?,
            // Refuse templates and ambiguous regular expressions. The known
            // initialisers have only arithmetic division following a value.
            b'`' => return None,
            b'<' if src[i..].starts_with("<!--") => return None,
            b'-' if src[i..].starts_with("-->") => return None,
            b'/' => {
                let prev = src[..i].trim_end();
                let tail = prev.rsplit(|c: char| !c.is_ascii_alphanumeric() && c != '_').next()?;
                let numeric_dot = prev.strip_suffix('.').and_then(|s| s.as_bytes().last()).is_some_and(u8::is_ascii_digit);
                // A quotient of a trigonometric function and another
                // expression occurs in legacy animation setup code.
                let trig = prev.strip_suffix(')').and_then(|v| v.rsplit_once('(')).is_some_and(|(name, arg)| {
                    (name.ends_with("sin") || name.ends_with("cos")) && arg.bytes().all(|c| ident(c) || b"+-*/. ".contains(&c))
                });
                if (tail.is_empty() && !numeric_dot && !trig && !prev.ends_with(']') && !prev.ends_with("()"))
                    || matches!(
                        tail,
                        "return"
                            | "throw"
                            | "typeof"
                            | "case"
                            | "void"
                            | "yield"
                            | "await"
                            | "new"
                            | "delete"
                            | "in"
                            | "instanceof"
                            | "of"
                            | "else"
                            | "do"
                    )
                {
                    return None;
                }
                i += 1;
            }
            b'.' if b.get(i + 1) == Some(&b'@') => {
                let end = i + 2 + b[i + 2..].iter().take_while(|v| ident(**v)).count();
                if end == i + 2 || !src[end..].starts_with(".toString()") {
                    return None;
                }
                out.push_str(&src[start..i]);
                out.push_str("[\"");
                out.push_str(&src[i + 1..end]);
                out.push_str("\"]");
                start = end;
                i = end;
            }
            b'i' if i == 0 || !ident(b[i - 1]) => {
                if let Some((from, to)) = alternate_lookup(&src[i..]) {
                    out.push_str(&src[start..i + from]);
                    i += to;
                    start = i;
                } else {
                    i += 1;
                }
            }
            _ => i += 1,
        }
    }
    if start == 0 {
        return None;
    }
    out.push_str(&src[start..]);
    Some(out)
}

/// Return a flat, depth-first list of elements, never an executable string.
/// The JS closure that owns this function also caps the total input per run.
pub(super) fn read_xml(_: &JsValue, args: &[JsValue], ctx: &mut Context) -> JsResult<JsValue> {
    let invalid = || JsNativeError::typ().with_message("unsupported or oversized 3D XML metadata");
    let source = args.first().and_then(JsValue::as_string).filter(|s| s.len() <= 65536).ok_or_else(invalid)?;
    let source = source.to_std_string_lossy();
    let options = roxmltree::ParsingOptions { allow_dtd: false, nodes_limit: 4096, entity_resolver: None };
    let document = roxmltree::Document::parse_with_options(source.trim_start_matches('\u{feff}'), options).map_err(|_| invalid())?;
    let mut rows: Vec<JsValue> = Vec::new();
    let mut remaining: usize = 8192;
    for node in document.descendants().filter(roxmltree::Node::is_element) {
        let depth = node.ancestors().skip(2).take(49).count();
        if depth > 48 {
            return Err(invalid().into());
        }
        let attrs = JsObject::with_null_proto();
        remaining = remaining.checked_sub(node.attributes().len()).ok_or_else(invalid)?;
        for attribute in node.attributes() {
            attrs.set(JsString::from(attribute.name()), JsString::from(attribute.value()), false, ctx)?;
        }
        let row: [JsValue; 4] =
            [depth.into(), JsString::from(node.tag_name().name()).into(), attrs.into(), JsString::from(node.text().unwrap_or("")).into()];
        rows.push(JsArray::from_iter(row, ctx).into());
    }
    Ok(JsArray::from_iter(rows, ctx).into())
}
