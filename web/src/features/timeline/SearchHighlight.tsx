import { createContext, type ReactNode, useContext, useMemo } from "react";
import { matchesHashtag, normalizeTerms, splitHighlights } from "./highlightSegments";
import styles from "./NoteContent.module.css";

/**
 * [#1201] 検索結果で当たった箇所を強調するための検索条件。検索画面の結果と、デッキの検索カラム
 * （filter.words のあるグローバルカラム）だけが SearchHighlightProvider で包む。ほかは null（強調しない）
 */
type SearchHighlightValue = { terms: readonly string[]; hashtags: readonly string[] };

const SearchHighlightContext = createContext<SearchHighlightValue | null>(null);

/** 中の本文（NoteContent。引用カードの中も）で、words と #hashtags に当たった箇所に下地を付ける */
export function SearchHighlightProvider({
  words,
  hashtags,
  children,
}: {
  words: readonly string[];
  hashtags: readonly string[];
  children: ReactNode;
}) {
  const wordsKey = words.join("\n");
  const hashtagsKey = hashtags.join("\n");
  const value = useMemo<SearchHighlightValue | null>(() => {
    const terms = normalizeTerms(wordsKey === "" ? [] : wordsKey.split("\n"));
    const tags = normalizeTerms(hashtagsKey === "" ? [] : hashtagsKey.split("\n")).map((tag) =>
      tag.replace(/^#/, ""),
    );
    return terms.length > 0 || tags.length > 0 ? { terms, hashtags: tags } : null;
  }, [wordsKey, hashtagsKey]);
  return <SearchHighlightContext.Provider value={value}>{children}</SearchHighlightContext.Provider>;
}

/** 本文のハッシュタグ（# を除いた名前）が検索のハッシュタグに当たるか。検索結果の外では常に false */
export function useHashtagHit(name: string): boolean {
  const value = useContext(SearchHighlightContext);
  return value !== null && matchesHashtag(name, value.hashtags);
}

/**
 * 文字列を、検索語に当たった箇所だけ <mark> で包んで出す（文字色は変えず、--link-weak の下地を付ける）。
 * all = true なら全体を包む（検索のハッシュタグに当たったハッシュタグ）。検索結果の外ではそのまま出す
 */
export function Highlighted({ text, all = false }: { text: string; all?: boolean }) {
  const value = useContext(SearchHighlightContext);
  if (all && text !== "") return <mark className={styles.hit}>{text}</mark>;
  if (value === null || value.terms.length === 0) return text;
  const segments = splitHighlights(text, value.terms);
  if (!segments.some((s) => s.hit)) return text;
  return segments.map((s, i) =>
    s.hit ? (
      // biome-ignore lint/suspicious/noArrayIndexKey: 断片は文字列の位置で決まり、並べ替わらない
      <mark key={i} className={styles.hit}>
        {s.text}
      </mark>
    ) : (
      s.text
    ),
  );
}
