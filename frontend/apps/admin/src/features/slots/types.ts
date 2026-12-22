export type SlotView = {
  slot: string;
  label: string;
  description: string;
  currentExtensionId: string | null;
  options: { extensionId: string; name: string }[];
};
