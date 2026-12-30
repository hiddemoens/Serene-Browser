/*
 * Serene integration for uBlock Origin.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

import { filteringBehaviorChanged } from './broadcast.js';

let enabled = true;
let pausedHosts = new Set();

export function sereneNeedsTopFrame() {
    return enabled === false || pausedHosts.size !== 0;
}

export function sereneAllows(url) {
    if (enabled === false) { return true; }
    if (pausedHosts.size === 0) { return false; }
    try {
        const { protocol, hostname } = new URL(url);
        return (protocol === 'http:' || protocol === 'https:') &&
            pausedHosts.has(hostname.replace(/^\[|\]$|\.$/g, ''));
    } catch {
        return false;
    }
}

export const sereneSettingsReady = new Promise(resolve => {
    // Let upstream start if the embedder cannot supply settings.
    const timer = setTimeout(resolve, 1500);
    const connect = () => {
        const port = browser.runtime.connectNative('sereneAdBlocking');
        port.onMessage.addListener(settings => {
            enabled = settings.enabled;
            pausedHosts = new Set(settings.pausedHosts);
            filteringBehaviorChanged();
            port.postMessage({ revision: settings.revision });
            clearTimeout(timer);
            resolve();
        });
        port.onDisconnect.addListener(() => {
            setTimeout(connect, 1000);
        });
    };
    connect();
});
