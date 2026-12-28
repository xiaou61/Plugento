import { useEffect, useState } from 'react';
import { Button, LogoutOutlined } from '@plugento/ui';
import './theme.css';

type Preset = 'white' | 'warm';

interface WorkbenchTheme {
  preset: Preset;
  accent: string | null;
}

const STORAGE_KEY = 'plugento.workbench.theme';
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;

/** 预设色卡数据：accent 经 HEX_COLOR 校验后写入 --wb-user-accent，色块直接展示，保留字面值。 */
const PRESETS: Array<{ id: Preset; label: string; accent: string; swatches: string[] }> = [
  { id: 'white', label: '白蓝（默认）', accent: '#2563eb', swatches: ['#2563eb', '#f5f7fb', '#0f172a'] },
  { id: 'warm', label: '暖白', accent: '#c2603f', swatches: ['#c2603f', '#f4f2ed', '#1f1e1c'] },
];

function readTheme(): WorkbenchTheme {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return { preset: 'white', accent: null };
    const parsed = JSON.parse(raw) as { preset?: unknown; accent?: unknown };
    return {
      preset: parsed.preset === 'warm' ? 'warm' : 'white',
      accent: typeof parsed.accent === 'string' && HEX_COLOR.test(parsed.accent) ? parsed.accent : null,
    };
  } catch {
    return { preset: 'white', accent: null };
  }
}

function applyTheme(theme: WorkbenchTheme) {
  const root = document.documentElement;
  if (theme.preset === 'warm') root.dataset.wbTheme = 'warm';
  else delete root.dataset.wbTheme;
  if (theme.accent) root.style.setProperty('--wb-user-accent', theme.accent);
  else root.style.removeProperty('--wb-user-accent');
}

/** 侧栏用户菜单（ADR-0059）：主题定制（ADR-0053：白蓝 / 暖白预设 + 自定义强调色）+ 退出登录，懒加载不占首屏预算。 */
export function UserMenuPanel({ userName, role, onLogout }: { userName: string; role: string; onLogout: () => void }) {
  const [theme, setTheme] = useState<WorkbenchTheme>(readTheme);

  useEffect(() => {
    applyTheme(theme);
    try {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(theme));
    } catch {
      // 隐私模式等存储不可用时仅本次生效
    }
  }, [theme]);

  const activePreset = PRESETS.find((item) => item.id === theme.preset) ?? PRESETS[0];
  const accent = theme.accent ?? activePreset.accent;

  return (
    <div className="plugento-theme-panel">
      <div className="plugento-user-menu-head">
        <span className="plugento-user-menu-name">{userName}</span>
        <span className="plugento-user-menu-role">{role}</span>
      </div>
      <div className="plugento-theme-panel-title">主题定制</div>
      <div className="plugento-theme-presets">
        {PRESETS.map((item) => (
          <button
            key={item.id}
            type="button"
            className={`plugento-theme-preset${theme.preset === item.id ? ' is-active' : ''}`}
            onClick={() => setTheme({ preset: item.id, accent: null })}
          >
            <span className="plugento-theme-swatches" aria-hidden="true">
              {item.swatches.map((color) => (
                <span key={color} style={{ background: color }} />
              ))}
            </span>
            <span>{item.label}</span>
          </button>
        ))}
      </div>
      <label className="plugento-theme-accent">
        <span>强调色</span>
        <span className="plugento-theme-accent-control">
          <input
            type="color"
            aria-label="自定义强调色"
            value={accent}
            onChange={(event) => setTheme({ preset: theme.preset, accent: event.target.value })}
          />
          <code>{accent}</code>
        </span>
      </label>
      <div className="plugento-theme-foot">
        <span>仅影响当前浏览器的工作台</span>
        <Button size="small" type="link" onClick={() => setTheme({ preset: 'white', accent: null })}>
          恢复默认
        </Button>
      </div>
      <div className="plugento-user-menu-logout">
        <Button block icon={<LogoutOutlined />} onClick={onLogout}>
          退出登录
        </Button>
      </div>
    </div>
  );
}
