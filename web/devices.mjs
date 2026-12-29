// Device choices are local to this tab. Only Enable input requests mic access.
export function devicePanel(audio, { modal, startMic, stopMic, pause, warn, check }) {
  const $ = (id) => document.getElementById(id);
  const api = navigator.mediaDevices;
  const initialHint = $('deviceHint').textContent;
  const selectable = typeof globalThis.AudioContext?.prototype.setSinkId === 'function';
  $('outputRow').hidden = !selectable;
  $('systemOutput').hidden = selectable;
  let revision = 0;
  let lastMeter = 0;

  function populate(element, devices, kind, chosen) {
    const options = [new Option('System default', '')];
    for (const device of devices) {
      if (device.kind !== kind || !device.deviceId || device.deviceId === 'default') continue;
      options.push(new Option(device.label || 'Device ' + options.length, device.deviceId));
    }
    const missing = !options.some((option) => option.value === chosen);
    if (missing) options.push(new Option('Disconnected', chosen));
    element.replaceChildren(...options);
    element.value = chosen;
    if (element === $('outputDevice') && audio.output?.gain.value === 0 && !audio.routing)
      element.selectedIndex = -1;
    return missing;
  }
  async function refresh() {
    const token = ++revision;
    if (!api?.enumerateDevices) return;
    try {
      const devices = await api.enumerateDevices();
      if (token !== revision) return;
      const spark = (kind) => devices.some((d) => d.kind === kind && /spark go usb/i.test(d.label));
      $('deviceHint').textContent = spark('audiooutput') && !spark('audioinput')
        ? 'Spark GO USB appears only as an output. Allow input access and check your system sound inputs. If the GO is missing on macOS 26, check the amp firmware.'
        : initialHint;
      const lostInput = populate($('inputDevice'), devices, 'audioinput', audio.inputId);
      const lostOutput = populate($('outputDevice'), devices, 'audiooutput', audio.outputId);
      if (lostInput && audio.mic) {
        stopMic();
        warn('Input disconnected. Select a connected input in Audio.');
      }
      if (lostOutput && !audio.routing) audio.loseOutput();
    } catch {
      if ($('audioDlg').open) warn('Unable to list devices. Check your browser permissions.');
    }
  }
  function sync() {
    $('soundCheck').hidden = !audio.mic;
    const track = audio.stream?.getAudioTracks()[0];
    $('enableInput').textContent = track ? 'Turn input off' : 'Enable input';
    $('enableInput').classList.toggle('primary', !track);
    $('enableInput').classList.toggle('outline', !!track);
    $('inputName').textContent = track ? track.label || 'System input' : 'Input off';
    $('tuneSource').textContent = track ? track.label || 'System input' : '';
    if (!track) {
      $('level').style.width = '0';
      $('levelText').textContent = 'Enable input to check signal';
      $('peak').textContent = '';
      $('channelRow').hidden = true;
    }
  }
  function meter({ count, peak, channel }) {
    if (!$('audioDlg').open || performance.now() - lastMeter < 60) return;
    lastMeter = performance.now();
    const db = Math.round(20 * Math.log10(Math.max(peak, 0.00001)));
    $('peak').textContent = db + ' dBFS';
    $('level').style.width = Math.max(0, Math.min(100, 100 + db / 0.7)) + '%';
    $('level').style.background = peak >= 0.99 ? '#ff846c' : 'var(--green)';
    $('levelText').textContent =
      peak >= 0.99 ? 'Clipping · lower gain' : db < -75 ? 'No signal · play a string'
      : db < -40 ? 'Quiet · try increasing gain' : 'Signal · channel ' + channel;
    $('channelRow').hidden = count <= 1;
    if ($('channel').options.length !== count + 1) {
      const options = [new Option('Auto · strongest', '0')];
      for (let i = 1; i <= count; ++i) options.push(new Option('Channel ' + i, String(i)));
      $('channel').replaceChildren(...options);
      $('channel').value = String(audio.channel <= count ? audio.channel : 0);
    }
  }
  audio.onOutputLost = () => {
    if ($('checkDlg').open) check.close();
    pause();
    $('outputDevice').selectedIndex = -1;
    warn('Output disconnected. Choose a connected device in Audio.');
  };
  api?.addEventListener?.('devicechange', refresh);
  $('devices').onclick = () => {
    modal('audioDlg');
    sync();
    refresh();
  };
  $('inputDevice').title = 'Choose the interface carrying your guitar';
  $('enableInput').onclick = async () => {
    if (audio.mic) stopMic();
    else await startMic();
    sync();
    await refresh();
  };
  $('inputDevice').onchange = async (e) => {
    const wasOn = audio.mic;
    if (wasOn) stopMic();
    audio.inputId = e.target.value;
    audio.channel = audio.boost = 0;
    $('channel').replaceChildren();
    $('boost').value = '0';
    $('gain').textContent = '+0 dB';
    if (wasOn) await startMic();
    sync();
  };
  $('outputDevice').onchange = async (e) => {
    warn();
    $('testOutput').disabled = $('outputDevice').disabled = true;
    try {
      await audio.route(e.target.value);
    } catch {
      warn('Could not use this output. Enable input for access, then reselect a connected device.');
      $('outputDevice').selectedIndex = -1;
    } finally {
      $('testOutput').disabled = $('outputDevice').disabled = false;
    }
  };
  $('testOutput').onclick = async () => {
    warn();
    try {
      await audio.enable();
      audio.note(69, 0.6, 0, audio.now, 0.15, 'test');
    } catch (e) {
      warn(e.message);
    }
  };
  $('boost').oninput = () => {
    audio.boost = +$('boost').value;
    $('gain').textContent = '+' + audio.boost + ' dB';
    audio.configureInput();
  };
  $('channel').onchange = () => {
    audio.channel = +$('channel').value;
    audio.configureInput();
  };
  $('deviceDone').onclick = () => $('audioDlg').close();
  $('audioDlg').onclose = () => audio.stop('test');
  return { meter, sync };
}
