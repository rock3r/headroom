# Use your hub away from home

Your Macs and phones can reach your Headroom Hub from any network. You do not open a port on your router. The way goes through two services of Cloudflare:

- **Cloudflare Tunnel** gives your hub a public name, such as `hub.example.com`. A program on the hub's computer, `cloudflared`, connects to Cloudflare from the inside.
- **Cloudflare Access** stands in front of that name. It lets in only devices that send a **service token**, which is an ID and a secret. The hub gives the token to the devices that you paired.

You need a Cloudflare account with a domain in it, and a hub in a version newer than 1.7.0. This guide uses `hub.example.com`. Use your own name in its place.

If all your devices use Tailscale already, you do not need this. Add the hub's Tailscale address in place of it.

## What Cloudflare can see

**Cloudflare can read what goes through the tunnel.** It ends the encryption of your device and starts a new one to your hub. This includes your limits, the names of your accounts and the token of the device. It also includes the sign-ins, if you move accounts or sign in to a provider while you are away from home.
At home, your devices connect to the hub directly, and Cloudflare sees nothing. So move your accounts at home.

## Set it up

Do the steps in this order. The name is then never open to everybody, not even for a moment.

### 1. Make the service token

1. In the [Cloudflare dashboard](https://dash.cloudflare.com/), open **Zero Trust**, **Access controls**, **Service credentials**, **Service Tokens**.
2. Select **Create Service Token**. Give it a name, such as "Headroom", and choose how long it is valid.
3. Copy the client ID and the client secret to your password manager. Cloudflare shows the secret only once.

When the token ends, your devices cannot reach the hub from outside until you enter a new one in the hub.

### 2. Protect the name with Access

1. Open **Zero Trust**, **Access controls**, **Applications**, and select **Create new application**. Choose **Self-hosted and private**.
2. Select **Add public hostname** and enter `hub.example.com`. Leave the path empty, so that Access protects everything.
3. Make a policy with the action **Service Auth**. Under **Include**, choose **Service Token** and the token from step 1. Do not use the action **Bypass**.
4. Add no other policy. Save the application.

### 3. Make the tunnel

1. Open **Networking**, **Tunnels**, and select **Create a tunnel**. Give it a name.
2. Run the command that Cloudflare shows on the computer of your hub. It installs `cloudflared` and starts it with the computer.
3. Add a published application with the name `hub.example.com`.
4. As the service, enter `https://localhost:8750`. If you run the hub in a container, use the address from `HUB_ADDRESS`, such as `https://192.168.1.20:8750`.
5. In the TLS settings of the application, turn on **No TLS Verify**. The hub has its own certificate, which `cloudflared` does not know.
6. If you see the setting **Protect with Access**, turn it on and choose the application from step 2. `cloudflared` then also refuses requests that did not come through Access.

`cloudflared` must run on the same computer as the hub. **No TLS Verify** means that it does not check who answers, and in a larger network somebody else could answer.

### 4. Tell the hub

1. Open the hub's dashboard at home. Select **Settings**. Under **Away from home**, select **Set up**.
2. Enter the public name, the client ID and the client secret.
3. Select **Check and turn on**.

The hub calls itself at the public name. It first tries without the token. If it gets an answer, the name is open to everybody, and the hub refuses to turn this on.

### 5. Let your devices connect once at home

Open Headroom on each device while it is at home, and open the page of the hub in **Settings**. The device then gets the name and the token. You do not have to pair it again.
To test it on a phone, turn off Wi-Fi and select **Check now**. The page shows the public name.

## Good to know

- **The dashboard does not work from outside.** Only the apps can use this way.
- **You pair a new device at home.** After that it can use the way from outside.
- **All devices have the same service token.** The token only opens the door to the hub. The hub also asks for the device's own token, so a device that you removed can read nothing.
- **If you lose a device,** remove it in the hub's dashboard. Then make a new service token in Cloudflare, delete the old one, and enter the new one in the hub. Your other devices get it the next time they connect at home.

## When it does not work

| The hub says | What to do |
|---|---|
| Nothing answers here | Check the name. A new name can need a few minutes. |
| Everybody can reach the hub here | Do step 2 again. Check that the application has the same name and no path. |
| Cloudflare refused this token | Check that the policy has the action **Service Auth** and contains this token. |
| Cloudflare cannot reach the hub | Check that `cloudflared` runs on the hub's computer. |
| This name leads to something else | Check the service of the tunnel, and the port `8750`. |
