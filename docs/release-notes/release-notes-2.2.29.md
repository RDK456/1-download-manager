1 download manager 2.2.29 (Windows and Android)

Security fix for settings backup (new in 2.2.28)
- A backup made with 2.2.28 contains your Jackett or Prowlarr API keys. On Windows it also contains the script (RPC) secret and the phone remote PIN. The 2.2.28 notes wrongly said keys were never included.
- This version leaves them out. Restoring keeps the ones already on the device.
- If you saved a backup with 2.2.28, delete it and make a new one. If you shared it, change those keys and the PIN.
- RSS feed addresses are still saved as typed, including any passkey in them.
