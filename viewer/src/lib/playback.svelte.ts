/** The song's audio and the moment every view shows. */
export class Playback {
  seconds = $state(0);
  playing = $state(false);
  durationSeconds = $state(0);
  private audio = new Audio();
  private address = "";

  constructor() {
    this.audio.onplay = () => this.followAudio();
    this.audio.onpause = () => {
      this.playing = false;
    };
    this.audio.ondurationchange = () => {
      this.durationSeconds = this.audio.duration;
    };
  }

  /** Loaded whole, so jumping works without range requests. */
  load(audio: Blob): void {
    this.clear();
    this.address = URL.createObjectURL(audio);
    this.audio.src = this.address;
  }

  clear(): void {
    this.audio.pause();
    this.audio.removeAttribute("src");
    URL.revokeObjectURL(this.address);
    this.seconds = 0;
    this.durationSeconds = 0;
  }

  toggle(): void {
    if (this.audio.paused) {
      void this.audio.play();
      return;
    }
    this.audio.pause();
  }

  seek(seconds: number): void {
    this.seconds = Math.min(Math.max(0, seconds), this.durationSeconds);
    this.audio.currentTime = this.seconds;
  }

  private followAudio(): void {
    this.playing = true;
    const update = () => {
      this.seconds = this.audio.currentTime;
      if (!this.audio.paused) requestAnimationFrame(update);
    };
    update();
  }
}
