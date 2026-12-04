export function validRecoveryReason(reason: string) {
  const trimmed = reason.trim();
  return trimmed.length >= 5 && trimmed.length <= 500 ? trimmed : null;
}
