// Test-only host. Produce a moving canvas and read binary input through real
// in-process WebRTC peers. Never capture or control the computer running tests.
(() => {
  const original = window.fetch.bind(window);
  const state = window.testPeer = { keys: [], pointer: [], popup: [], offers: 0, opened: false };
  const NativePeer = window.RTCPeerConnection;
  window.RTCPeerConnection = class extends NativePeer {
    constructor(config) {
      super(config);
      state.receiver = this;
    }
  };
  const status = {
    name: 'Test Mac', platform: 'macos', screenRecording: true, accessibility: true,
    virtualDisplays: false, codecs: ['H264'], sameDevice: false,popupControl:true,
    displays: [{ id: 'main', primary: true, name: 'Display', width: 960, height: 540,
      pixelWidth: 960, pixelHeight: 540, refreshRate: 60 }],
  };
  async function connect(request) {
    state.offers++;
    state.fps = request.fps;
    const canvas = document.createElement('canvas');
    canvas.width = 960;
    canvas.height = 540;
    const ctx = canvas.getContext('2d');
    const render = now => {
      ctx.fillStyle = '#0b2434';
      ctx.fillRect(0, 0, canvas.width, canvas.height);
      ctx.fillStyle = '#23516a';
      for (let x = 0; x < canvas.width; x += 60) ctx.fillRect(x, 0, 1, canvas.height);
      for (let y = 0; y < canvas.height; y += 60) ctx.fillRect(0, y, canvas.width, 1);
      ctx.fillStyle = '#d3f4ff';
      ctx.font = 'bold 36px sans-serif';
      ctx.fillText('WebRTC  /  LOCAL TEST', 48, 120);
      ctx.fillStyle = '#4adebb';
      ctx.fillRect(0, 270, (now / 4) % canvas.width, 12);
      requestAnimationFrame(render);
    };
    render(0);
    const stream = canvas.captureStream(60);
    const pc = state.pc = new NativePeer({ iceServers: [] });
    pc.ondatachannel = ({channel}) => {
      channel.binaryType = 'arraybuffer';
      if (channel.label === 'input') {
        state.channel = channel;
        state.opened = true;
      }
      channel.onmessage = ({data}) => {
        if (data === 'video-ready') state.videoReady = true;
        if (typeof data === 'string') {
          if(data.startsWith('{')) {
            const request=JSON.parse(data);
            if(['window-begin','window-move','window-resize'].includes(request.type)){
              state.popup.push(request.type);
              if(request.type!=='window-begin')channel.send('alpha-window-finished');
            }
          }
          return;
        }
        const bytes = new Uint8Array(data);
        if ([5,6].includes(bytes[0])) {
          state.keys.push([bytes[0],bytes[1],new TextDecoder().decode(bytes.subarray(4))]);
        } else state.pointer.push(bytes[0]);
      };
    };
    if (state.receiver.iceGatheringState !== 'complete') {
      await new Promise(resolve => {
        const timer = setTimeout(resolve, 1250);
        state.receiver.onicegatheringstatechange = () => {
          if (state.receiver.iceGatheringState === 'complete') { clearTimeout(timer); resolve(); }
        };
      });
    }
    await pc.setRemoteDescription({ type: 'offer', sdp: request.sdp });
    for (const line of state.receiver.localDescription.sdp.match(/^a=candidate:.*$/gm) || []) {
      await pc.addIceCandidate({candidate:line.slice(2),sdpMid:'0',sdpMLineIndex:0});
    }
    pc.addTrack(stream.getVideoTracks()[0], stream);
    await pc.setLocalDescription(await pc.createAnswer());
    if (pc.iceGatheringState !== 'complete') await new Promise(resolve => {
      const timer = setTimeout(resolve, 1800);
      pc.onicegatheringstatechange = () => {
        if (pc.iceGatheringState === 'complete') { clearTimeout(timer); resolve(); }
      };
    });
    return { sdp: pc.localDescription.sdp, sessionID: 'local-video-test' };
  }
  window.fetch = async (path, options) => {
    if (!String(path).startsWith('/api/')) return original(path, options);
    const json = (obj, status = 200) => new Response(JSON.stringify(obj), {status});
    if (path === '/api/auth/password' && location.search.includes('login')) {
      state.logins = (state.logins || 0) + 1;
      state.seconds = Number(options.headers['X-AlphaRemote-Login-Seconds']);
      state.signedIn = true;
      return json({ session: 'e'.repeat(64), loginSeconds: state.seconds });
    }
    if (path === '/api/auth/logout') {
      state.signedIn = false;
      return json({});
    }
    if (path === '/api/status') {
      if (location.search.includes('login') && !state.signedIn) return json({code:'password-required',authRequired:true},401);
      return json(status);
    }
    if (path === '/api/offer') {
      try { return json(await connect(JSON.parse(options.body))); }
      catch (e) { state.error = e.name; throw e; }
    }
    return json({});
  };
})();
