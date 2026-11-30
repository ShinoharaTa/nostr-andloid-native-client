import { useT } from "../../i18n";
import {
  type StatusButtonPlace,
  setStatusButtonPlace,
  useStatusButtonPlace,
} from "../status/statusButtonPlace";
import styles from "./SettingsSections.module.css";

/**
 * [#1045] ステータスの更新ボタンの置き場所（投稿ボタンの上 / 自分のアイコンのメニュー。既定はボタン）。
 * ネイティブ SettingsScreen.kt の status_place_title と同じく、時刻の表示の下・Yo の表示の上に置く。
 * localStorage のみで NIP-78 の同期には入れない。
 */
export function StatusButtonSettings() {
  const t = useT();
  const place = useStatusButtonPlace();
  const choice = (value: StatusButtonPlace, label: string) => (
    <button
      type="button"
      className={styles.choice}
      aria-pressed={place === value}
      onClick={() => setStatusButtonPlace(value)}
    >
      {label}
    </button>
  );
  return (
    <div className={styles.block}>
      <h3 className={styles.caption}>{t("status_place_title")}</h3>
      <p className={styles.desc}>{t("status_place_desc")}</p>
      <div className={styles.choices}>
        {choice("button", t("status_place_button"))}
        {choice("menu", t("status_place_menu"))}
      </div>
    </div>
  );
}
