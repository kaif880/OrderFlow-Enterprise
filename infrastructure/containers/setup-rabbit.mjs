const roles = ['order', 'inventory', 'payment', 'notification'];
const settings = process.env;
const operator = settings.ORDERFLOW_RABBITMQ_USER;
const vhost = settings.ORDERFLOW_RABBITMQ_VHOST;
const credentials = roles.map((role) => ({
  role,
  username: settings[`ORDERFLOW_${role.toUpperCase()}_RABBIT_USER`],
  password: settings[`ORDERFLOW_${role.toUpperCase()}_RABBIT_PASSWORD`],
}));

function checkSettings() {
  const passwords = [settings.ORDERFLOW_RABBITMQ_PASSWORD, ...credentials.map(({ password }) => password)];
  if (!vhost || new Set([operator, ...credentials.map(({ username }) => username)]).size !== 5
    || credentials.some(({ username }) => !username) || !operator
    || new Set(passwords).size !== 5
    || passwords.some((password) => !password || password.length < 16 || password.startsWith('CHANGE_ME_'))) {
    throw new Error('Set five distinct RabbitMQ users and strong passwords, and configure the virtual host.');
  }
}

async function configure() {
  checkSettings();
  const authorization = `Basic ${Buffer.from(`${operator}:${settings.ORDERFLOW_RABBITMQ_PASSWORD}`).toString('base64')}`;
  const headers = { authorization, 'content-type': 'application/json' };
  async function put(path, payload, operation) {
    let response;
    try {
      response = await fetch(`http://rabbitmq:15672/api/${path}`, {
        method: 'PUT', headers, body: JSON.stringify(payload), signal: AbortSignal.timeout(8000),
      });
    } catch {
      throw new Error(`RabbitMQ ${operation} could not reach the management endpoint.`);
    }
    if (!response.ok) throw new Error(`RabbitMQ ${operation} failed with HTTP ${response.status}.`);
  }

  for (const { role, username, password } of credentials) {
    const account = encodeURIComponent(username);
    const objects = `^orderflow\\.(?:(?:events|dlx)\\.exchange$|${role}\\.)`;
    await put(`users/${account}`, { password, tags: '' }, `${role} account configuration`);
    await put(`permissions/${encodeURIComponent(vhost)}/${account}`,
      { configure: objects, write: objects, read: objects }, `${role} permissions configuration`);
  }
  console.log('Configured four scoped RabbitMQ application accounts.');
}

try {
  await configure();
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
