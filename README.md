<div align="center">

# 📺 CloudStream TV

### CloudStream, tuned for your Fire TV Stick. Smooth 4K, comfy couch. 🛋️🍿

<a href="https://github.com/khalsatorrent-droid/cloudstreamtv/releases/download/pre-release/cloudstream-firestick-4k.apk"><img src=".github/images/download-cloudstream-pre.png" alt="Download CloudStream TV for Fire TV" width="430"/></a>

</div>

---

## 🤔 What is this?

[CloudStream](https://github.com/recloudstream/cloudstream) is a free video app with no ads. **CloudStream TV** is the same app with the same extensions, adjusted to run better on an **Amazon Fire TV Stick**.

Think of the original as a good car 🚗, and this as the same car with tyres made for your road. 🛞

> ⚠️ **It starts empty!** The app comes with no videos. It's like a new TV with no channels: you choose what to add, using **extensions**. [Step 3](#step-3) shows where.

---

## ✅ Will it work on my stick?

| Device | Works? |
|---|:-:|
| 🔥 Fire TV Stick **4K**, **4K Plus** or **4K Max** that runs **Fire OS** | ✅ Made for these |
| 📺 Other Fire TVs that run **Fire OS** | 👍 Should work, but not tuned for them |
| 🚫 Anything that runs **Vega OS**, like the Stick **4K Select** and some newer sticks | ❌ Can't install it |

🔎 **Not sure?** On the Fire TV, open **Settings → My Fire TV → About** and look at the software version. If it says **Fire OS**, you're good to go. If it says **Vega**, this app can't be installed.

---

## 🚀 Set it up

### 🔓 Step 1: Let your Fire TV install it

1. From the Amazon Appstore, install the free app **Downloader**. 🟠
2. Open **Settings → My Fire TV → Developer options → Install unknown apps** and turn on **Downloader**.

> 🕵️ **Can't see Developer options?** Open **Settings → My Fire TV → About** and click the device's name **7 times**. It's a secret knock! ✊

### ⬇️ Step 2: Download and install

1. Open **Downloader** and type this address:

   ```
   https://github.com/khalsatorrent-droid/cloudstreamtv/releases/download/pre-release/cloudstream-firestick-4k.apk
   ```

2. Press **Go**, wait for the download, then choose **Install**. 🎉

It's called **CloudStream TV**. Not on your home screen? Look in **Your Apps & Channels → See All**.

> 💡 Typing with a remote is no fun. The Fire TV phone app has a keyboard, so you can paste the address instead. 📱

<a id="step-3"></a>
### 🧩 Step 3: Add extensions

1. In the app, open **Settings → Extensions → Add repository**.
2. Type the address or short code of the repository you want. A **repository** is like a small shop shelf full of extensions. 🛒
3. Open it and install the extensions you like.

🔐 Extensions are made by other people, not by this project. Only add ones you trust, and only watch what you have the right to watch.

### 🔄 Step 4: Relax

The app offers you new versions by itself. To check yourself, open **Settings → Updates and Backup → Check for Update**.

Already have the official CloudStream? Keep it! This one installs next to it. 👯

---

## ✨ What's better on the TV?

- 🎞️ **Smoother 4K:** it loads further ahead, so big films stutter less
- 🌈 **Better colours:** HDR and Dolby Vision are handled in ways the stick can cope with
- 🔊 **Easier sound:** it prefers Dolby sound that your TV or soundbar can play directly
- 🎮 **Made for the remote:** quicker page changes and faster scrolling when you hold a button
- 🗂️ **See all:** open a whole category as one big grid
- 🙅 **Fewer interruptions:** extensions can't throw pop-ups over your film

---

## ⚙️ Settings worth trying

You don't *have* to touch anything. If you're curious, these are in **Settings → Player**:

| Setting | Turn it on if… |
|---|---|
| 🎬 **Match frame rate** | Slow camera moves look jerky. The screen goes black for a moment while the TV switches; that's normal |
| 🌈 **Dolby Vision profile 7** → *Convert to Dolby Vision 8.1* | You have a Dolby Vision TV and play big Blu-ray files |
| 🔈 **Stereo downmix** | Voices are too quiet on plain TV speakers |
| ⚡ **Parallel connections** | Videos load slowly although your internet is fast |
| 📊 **Show playback stats** | You want to see why something stutters |

On the Fire TV itself, in **Settings → Display & Sounds → Display**:

- Turn on **Match Original Frame Rate** if you use *Match frame rate* in the app
- Set **Dynamic Range Settings** to **Adaptive**. *Always HDR* can make normal videos look washed out 🫥

---

## 🆘 Something's not working?

| Problem | Try this |
|---|---|
| 📭 The app is empty | That's normal at first! Add extensions ([Step 3](#step-3)) |
| 🚫 "App not installed" | Check that you have free space, then restart the Fire TV and try again |
| 🔎 I can't find the app | **Your Apps & Channels → See All** |
| 🐌 It's slow after an update | Leave the TV idle overnight. Fire OS speeds it up by itself |
| ⬛ Sound but no picture, or the reverse | **Settings → Player →** turn on **Standard playback engine** |
| 🌀 A video keeps loading | Pick another source, or try **Parallel connections** |
| 🎨 Strange colours | Turn on **Play Dolby Vision as HDR10** |
| 🌑 HDR looks too dark or flickers | Turn on **Remove HDR10+** |

🙏 Please **don't report problems with this version to the CloudStream team**. They didn't make these changes.

---

## 📖 Tiny dictionary

- **Extension** 🧩: an add-on that gives the app something to play
- **Repository** 🛒: a list of extensions you can install from
- **APK** 📦: an Android app's install file
- **HDR / Dolby Vision** 🌈: brighter, richer colours on TVs that support them
- **Frame rate** 🎞️: how many pictures per second a video shows
- **Buffer** 🪣: the bit of video loaded ahead of time, so it doesn't stop

---

## 🤖 Made with AI

The Fire TV changes were made with the help of AI (Claude by Anthropic), which wrote the code, commits and pull requests in this repo. Every release is built and unit tested automatically before it's published, but it has not been reviewed the way the official CloudStream code is.

---

## 🤓 For developers

<details>
<summary><b>Technical changes from CloudStream</b></summary>

**Playback**
- Larger reads over TCP (QUIC costs too much CPU on a stick), no web cache for video, and a read-ahead buffer kept outside the Java heap (patched media3, see `media3-patches/`) so garbage collection does not stall 4K playback.
- **Frame rate matching**: *Off* (default), *On start*, or *On start and stop*. The format is read before playback where possible, so the TV switches behind a loading screen, and the real frame rate of mkv files is measured. *Match resolution* (off by default) also switches the TV's resolution, never below 720p.
- **Tunneled playback** on the TV, unless *Standard playback engine* or *Skip silence* is on.
- **Dolby Vision**: profile 7 plays as HDR10 by default, or is converted to 8.1 on the fly. Optional: convert profile 5 to 8.1, play profile 8 as HDR10 (mkv), remove HDR10+.
- **Audio**: a Dolby Digital (Plus) track is chosen over TrueHD/DTS-HD in the same language, so it can be passed through. Optional: stereo downmix, volume boost, skip silence.
- **Buffering**: back buffer, resume-loading threshold and parallel connections.
- **Standard playback engine** (off by default): stock media3 buffering and extractors, OkHttp, no tunneling.
- Hardware video decoders first, and the background source search stops once a video plays.
- **Playback stats**: frame rate (stated and measured), refresh rate, dropped frames, decoder, buffer, audio, tunneling, memory and GC.

**Interface and fixes**
- *See all* tile on category rows, opening a grid that keeps loading pages.
- Lists lay out the next posters ahead of the remote and keep posters in memory.
- Extensions cannot open other apps or draw windows over the app through their context.
- Own package name `com.lagradost.cloudstream3.firetv`, a TV banner, and ARM libraries only.
- Simkl sign-in on the TV by code and QR code.
- Baseline profile for startup and settings screens.

</details>

<details>
<summary><b>Maintaining this fork</b></summary>

- **Releases**: a push to `master` builds the Fire TV apk (`.github/workflows/firestick-release.yml`) and replaces the `pre-release` release, including the fixed-name `cloudstream-firestick-4k.apk`. Changes to only `.md` or `.json` files do not trigger it.
- **Account keys**: Simkl, MAL and AniList sign-in need keys stored as repository secrets (*Settings → Secrets and variables → Actions*): `SIMKL_CLIENT_ID`, `SIMKL_CLIENT_SECRET`, `MAL_KEY`, `ANILIST_KEY`. For Simkl, create an app in the Simkl developer settings with the redirect URI `cloudstreamapp://simkl`. The build log says whether the Simkl key is set, without printing it.
- **Updating from CloudStream**: merge `recloudstream/cloudstream` `master` into this fork. The Fire TV changes live mostly in `ui/player` (`CS3IPlayer`, `FrameRateMatcher`, `VideoFrameRateProbe`, `UpdatedMatroskaExtractor`, `dolbyvision/`), the home adapters and `app/build.gradle.kts`.

</details>

<details>
<summary><b>The original CloudStream README</b></summary>

[![Discord](https://invidget.switchblade.xyz/5Hus6fM)](https://discord.gg/5Hus6fM)

## Table of Contents: 
+ [About Us:](#about_us)
+ [Installation Steps:](#install_rules)
+ [Contributing:](#contributing)
+ [Issues:](#issues)
  + [Bugs Reports:](#bug_report)
  + [Enhancement:](#enhancment)
+ [Extension Development:](#extensions)
+ [Language Support:](#languages)
+ [Further Sources](#contact_and_sources)


<a id="about_us"></a>

## About us: 

**CloudStream is a media center that prioritizes and emphasizes complete freedom and flexibility for users and developers.** 

CloudStream is an extension-based multimedia player with tracking support. There are extensions to view videos from: 

+ [Librevox (audio-books)](https://librivox.org/) 
+ [Youtube](https://www.youtube.com/)
+ [Twitch](https://www.twitch.tv/)
+ [iptv-org (A collection of publicly available IPTV (Internet Protocol television) channels from all over the world.)](https://github.com/iptv-org/iptv) 
+ [nginx](https://nginx.org/)
+ And more... 


**Please don't create illegal extensions or use any that host any copyrighted media.** For more details about our stance on the DMCA and EUCD, you can read about it on our organization: [reCloudStream](https://github.com/recloudstream)

#### Important Copyright Note: 

Our documentation is unmaintained and open to contributions; therefore, apps and sources, extensions in recommended sources, and recommended apps are not officially moderated or endorsed by CloudStream; if you or another copyright owner identify an extension that breaches your copyright, please let us know. 


#### Features:
+ **AdFree**, No ads whatsoever
+ No tracking/analytics
+ Bookmarks
+ Phone and TV support
+ Chromecast
+ Extension system for personal customization


<a id="install_rules"></a>

## Installation: 

Our documentation provides the steps to install and configure CloudStream for your streaming needs.

[Getting Started With CloudStream:](https://recloudstream.github.io/csdocs/)

<a id="contributing"></a>

## Contributing:
We **happily** accept any contributions to our project. To find out where you can start contributing towards the project, please look [at the CloudStream issues tab](https://github.com/recloudstream/cloudstream/issues)



<a id="issues"></a> 
 
### Issues: 
While we **actively** accept issues and pull requests, we do require you fill out an [template](https://github.com/recloudstream/cloudstream/issues/new/choose) for issues. These include the following:

<a id="bug_report"></a>

- [Bug Report Template: ](https://github.com/recloudstream/cloudstream/issues/new?assignees=&labels=bug&projects=&template=application-bug.yml)
  - For bug reports, we want as much info as possible, including your downloaded version of CloudeStream, device and updated version (if possible, current API),
    expected behavior of the program, and the actual behavior that the program did, most importantly we require clear, reproducible steps of the bug. If your bug can't be       reproduced, it is unlikely we'll work on your issue.
    
<a id="enhancment"></a>
  
- [Feature Request Template: ](https://github.com/recloudstream/cloudstream/issues/new?assignees=&labels=enhancement&projects=&template=feature-request.yml)
  - Before adding a feature request, please check to see if a feature request already has been requested.  


### Extensions:
 
**Further details on creating extensions for CloudStream are found in our documentation.**

[Guide: For Extension Developers](https://recloudstream.github.io/csdocs/devs/gettingstarted/) 

<a id="contact_and_sources"></a>

## Further Sources: 

As well as providing clear install steps, our [website](https://dweb.link/ipns/cloudstream.on.fleek.co/) includes a wide variety of other tools, such as: 
- [Troubleshooting](https://recloudstream.github.io/csdocs/troubleshooting/)
- [Further CloudStream Repositories](https://recloudstream.github.io/csdocs/repositories/) 
- Set-Up for other devices, such as:
  - [Android TV](https://recloudstream.github.io/csdocs/other-devices/tv/)
  - [Windows](https://recloudstream.github.io/csdocs/other-devices/windows/)
  - [Linux](https://recloudstream.github.io/csdocs/other-devices/linux/)
- And more...

<a id="languages"> </a>  

### Supported languages:

Even if you can't contribute to the code or documentation, we always look for those who can contribute to translation and language support. Your contribution is exceptionally appreciated; you can check our translation from the figure below. 

<a href="https://hosted.weblate.org/engage/cloudstream/">
  <img src="https://hosted.weblate.org/widgets/cloudstream/-/app/multi-auto.svg" alt="Translation status" />
</a>

</details>

---

## 💛 Thank you

- **[CloudStream](https://github.com/recloudstream/cloudstream)** and its contributors, who made the app this is built on
- **[NuvioTV](https://github.com/NuvioMedia/NuvioTV)**, the source of several playback options and the Dolby Vision conversion

---

## 📄 License

Free and open source under the **[GNU GPL v3.0](LICENSE)**, the same license as CloudStream. In plain words:

| | |
|:-:|---|
| ✅ | **Use it** for anything |
| ✅ | **Change it** and make it your own |
| ✅ | **Share it**, even for money |
| 📌 | **If you share a version, share its source code too**, under this same license, with the notices kept and your changes marked |
| ⚠️ | **No warranty:** it comes as it is |

> 🧩 This covers the app, not extensions made by others or the videos you watch. Those belong to their owners.

<sub>This is just a friendly summary. The [LICENSE](LICENSE) file is what counts. CloudStream TV is not affiliated with Amazon or the CloudStream team.</sub>
