import { useT } from "../../i18n";
import { type SingleColumnNav, setSingleColumnNav, useSingleColumnNav } from "../../ui/singleColumnNav";
import styles from "./SettingsSections.module.css";

/**
 * [#1058] シングルカラムのナビゲーションの置き場所（幅に合わせる / 下のバー。既定は幅に合わせる）。
 * ネイティブ SettingsScreen.kt の single_nav_title と同じく、ステータスの更新ボタンの下・Yo の表示の上に置く。
 * localStorage のみで NIP-78 の同期には入れない。
 */
export function SingleColumnNavSettings() {
  const t = useT();
  const nav = useSingleColumnNav();
  const choice = (value: SingleColumnNav, label: string) => (
    <button
      type="button"
      className={styles.choice}
      aria-pressed={nav === value}
      onClick={() => setSingleColumnNav(value)}
    >
      {label}
    </button>
  );
  return (
    <div className={styles.block}>
      <h3 className={styles.caption}>{t("web_single_nav_title")}</h3>
      <p className={styles.desc}>{t("web_single_nav_desc")}</p>
      <div className={styles.choices}>
        {choice("auto", t("web_single_nav_auto"))}
        {choice("bottom", t("web_single_nav_bottom"))}
      </div>
    </div>
  );
}
