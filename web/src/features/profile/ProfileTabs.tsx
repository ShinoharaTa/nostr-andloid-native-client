import { useT } from "../../i18n";
import styles from "./ProfileTabs.module.css";

export type ProfileTab = "posts" | "media" | "articles" | "lists";

const TABS: readonly ProfileTab[] = ["posts", "media", "articles", "lists"];

function tabLabel(t: ReturnType<typeof useT>, key: ProfileTab): string {
  switch (key) {
    case "posts":
      return t("tab_posts");
    case "media":
      return t("tab_media");
    case "articles":
      return t("tab_articles");
    case "lists":
      return t("tab_lists");
  }
}

/**
 * プロフィールのタブ（ネイティブ ProfileTabs）。投稿（返信込み）/ メディア / 記事（#534。kind:30023。0 件でも出す）/
 * リスト（#530。NIP-51 セット）。sticky = スクロールで上端に張り付く（Compact）。loading = 下の線に取得中のバー（#1066）。
 */
export function ProfileTabs({
  tab,
  onChange,
  sticky = false,
  loading = false,
}: {
  tab: ProfileTab;
  onChange: (tab: ProfileTab) => void;
  sticky?: boolean;
  /** [#1066] 開いているタブの最初の取得中。下の線に細いバーを流す（デッキのカラムの .progress と同じ） */
  loading?: boolean;
}) {
  const t = useT();
  return (
    // [#1066] 取得中のバーは tablist の外（tablist の子は tab だけ）。見た目は下の線に重ねる
    <div className={styles.tabs} data-sticky={sticky}>
      <div role="tablist" aria-label={t("web_profile_tabs_label")} className={styles.list}>
        {TABS.map((key) => (
          <button
            key={key}
            type="button"
            role="tab"
            id={`profile-tab-${key}`}
            aria-selected={tab === key}
            aria-controls="profile-tabpanel"
            className={styles.tab}
            onClick={() => onChange(key)}
          >
            <span className={styles.label}>{tabLabel(t, key)}</span>
            <span className={styles.bar} aria-hidden="true" />
          </button>
        ))}
      </div>
      {loading && <div className={styles.progress} role="progressbar" aria-label={t("loading")} />}
    </div>
  );
}
