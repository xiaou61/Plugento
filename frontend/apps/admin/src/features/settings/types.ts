export type SettingItemView = {
  key: string;
  label: string;
  description: string;
  type: string;
  value: boolean | number;
  defaultValue: boolean | number;
  overridden: boolean;
  min: number | null;
  max: number | null;
};

export type SettingGroupView = {
  key: string;
  title: string;
  description: string;
  items: SettingItemView[];
};

export type SettingsView = { groups: SettingGroupView[] };

export function draftFromSettings(view: SettingsView | null): Record<string, boolean | number> {
  const out: Record<string, boolean | number> = {};
  view?.groups.forEach((group) =>
    group.items.forEach((item) => {
      out[item.key] = item.value;
    }),
  );
  return out;
}
