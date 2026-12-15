import { qrVersion } from 'my-companion/pairing'
import 'piu/MC'
import 'piu/QRCode'
import { ActionButton } from 'ui-controls'
import { uiStyles } from 'ui-theme'

const messages = {
  CONFIRM: ['Erase local credentials?', 'Cloud owner will remain.'],
  NO_CREDENTIALS: ['No credentials', 'Use local configureDevice to provision.'],
  EXPIRED: ['Code expired', 'Refresh to get a new code.'],
  BOUND: ['Paired', 'Manage this device in the app.'],
  DISABLED: ['Device disabled', 'Contact the administrator.'],
  UNSUPPORTED: ['Pairing unavailable', 'Check platform gateway mode.'],
  CONNECTING: ['Checking device...', ''],
  OFFLINE: ['Offline', 'Waiting for Wi-Fi...'],
  RESET_FAILED: ['Erase failed', 'Check Flash and revoke the token.'],
}

export function pairingView(application, actions) {
  let page, current, countdown
  return (state, ticket, seconds) => {
    if (ticket && ticket === current) {
      countdown.string = `${seconds}s`
      return
    }
    if (page) application.remove(page)
    page = current = countdown = undefined
    if (!state) return
    const styles = uiStyles()
    const label = (string, top, style = styles.body) =>
      new Label(null, { left: 0, right: 0, top, height: 30, string, style })
    const button = (icon, text, top, onTap, tone = 'default') =>
      new ActionButton({ icon, label: text, onTap, tone }, { left: 198, width: 116, top, height: 44 })
    const contents = []
    const confirm = state === 'CONFIRM'
    if (ticket) {
      countdown = new Label(null, {
        left: 198,
        width: 116,
        top: 20,
        height: 32,
        string: `${seconds}s`,
        style: styles.brand,
      })
      contents.push(
        new Container(null, {
          left: 4,
          top: 10,
          width: 188,
          height: 188,
          skin: new Skin({ fill: 'white' }),
          contents: [
            new QRCode(null, { width: 152, height: 152, string: ticket.qrUrl, maxVersion: qrVersion(ticket.qrUrl) }),
          ],
        }),
        new Label(null, { left: 4, width: 188, top: 202, height: 32, string: ticket.shortCode, style: styles.brand }),
        countdown,
      )
      current = ticket
    } else {
      const [title, hint] = messages[state] ?? ['Pairing failed', state]
      contents.push(label(title, 28, styles.brand), label(hint, 62))
    }
    if (confirm) contents.push(button('check', 'Erase', 112, actions.confirm, 'danger'))
    else if (!['NO_CREDENTIALS', 'BOUND', 'DISABLED', 'RESET_FAILED', 'CONNECTING'].includes(state))
      contents.push(button('retry', 'Refresh', 112, actions.refresh, 'accent'))
    contents.push(button('close', confirm ? 'Cancel' : 'Close', 168, actions.close))
    page = new Container(null, {
      left: 0,
      top: 0,
      width: 320,
      height: 240,
      active: true,
      skin: styles.screen,
      contents,
    })
    application.add(page)
  }
}
