/**
 * 登录页「记住我」的本地持久化：只记 tenantId / username / rememberMe。
 * 严禁把密码（明文或任何形式）写进 localStorage——历史版本写过的 password 键在读取/保存时顺手清掉。
 */
export interface RememberedLogin {
  tenantId: string;
  username: string;
  rememberMe: boolean;
  /** 永远为空串：登录页不再回填密码。保留字段是为了不改 LoginData 的既有形状。 */
  password: string;
}

type StorageLike = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>;

const LEGACY_PASSWORD_KEY = 'password';

export function readRememberedLogin(storage: StorageLike = localStorage): RememberedLogin {
  const tenantId = storage.getItem('tenantId');
  const username = storage.getItem('username');
  const rememberMe = storage.getItem('rememberMe');
  // 清掉旧版本可能留在同机上的明文密码
  storage.removeItem(LEGACY_PASSWORD_KEY);
  return {
    tenantId: tenantId === null ? '000000' : tenantId,
    username: username === null ? '' : username,
    rememberMe: rememberMe === 'true',
    password: ''
  };
}

export function saveRememberedLogin(
  storage: StorageLike,
  data: { tenantId: string | number; username: string; password?: string },
  rememberMe: boolean
): void {
  storage.removeItem(LEGACY_PASSWORD_KEY);
  if (rememberMe) {
    storage.setItem('tenantId', String(data.tenantId));
    storage.setItem('username', String(data.username));
    storage.setItem('rememberMe', 'true');
  } else {
    storage.removeItem('tenantId');
    storage.removeItem('username');
    storage.removeItem('rememberMe');
  }
}
