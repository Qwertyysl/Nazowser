# Changelog

The first heading is the version of the app. Every APK gets a new one.

## 0.2.12

- On pages made for a big screen, a tap on a small field makes the page larger and brings the field to the middle, ready to type in
- The slider for connections is gone from the settings too. The Booster switch before a download is all there is to choose

## 0.2.11

- The question before a download is a small card: what the file is, a Booster switch in place of the slider, and a pencil to rename it
- The card folds up into three dots, which fly to the menu and become its three dots. A tick shows there when the file is done

## 0.2.10

- Updates go straight to the newest version. The app could offer the one before it, when it had stayed open since that came out. A Refresh button looks again at any time
- On the pages for hand-held scanners, GRN No and GRA No get the number pad too, like GRR No

## 0.2.9

- The address opens in a window in the middle of the screen, with the page blurred behind it. A long one is shown over several lines, so a tap goes straight to the part you want to change, then Go
- On the pages a business system has for hand-held scanners (/pda/), what you type or scan becomes capitals by itself. Signing in is left as you type it
- There, the number of a receiving record (GRR No) gets the number pad at once

## 0.2.8

- Works on Android 9 and 10 too. On Android 9 the app asks once before it may save files in the Download folder
- Before Android 11, saved passwords open with the phone's own lock screen: finger, PIN, pattern or password

## 0.2.7

- One tap on a saved password now signs you in: it fills in the name and password and presses the sign-in button. If the page wants something else first, such as a branch or "I am not a robot", it stops there for you. Settings, Passwords has a switch for it
- Data saver: harmless cookies that news sites set no longer stop their pictures from being compressed. Cookies that may tell who you are still do
- The leaf now says how many pictures came in full, and why
- Smaller pictures on more sites, also without compression
- Data saver, Balanced: the app now asks once about compression when a page would have needed it. Until now it asked only at the highest level, and without compression next to nothing was saved. A tap beside the question no longer counts as no
- Pages no longer wait for pictures while the data saver makes them small. The Rust core gets several at once, on many pages all of them together before the engine comes for each, and scripts go ahead meanwhile
- The engine starts while the app is still being drawn, and has a process ready for the first page
- Up to 256 MB of what pages may keep is kept, depending on the room the phone has, so sites you come back to load less
- The phone prepares the app's own code ahead of time, for smoother starts after the first day

## 0.2.6

- A download you cancel stops at once, and so does the ring around the menu button. Before, both went on until Undo was gone. Undo takes the download up where it was

## 0.2.5

- Pages get a tenth of the hiding rules they got before. The rest is looked up by the Rust core for what the page really holds, so long pages show with less work
- Your own DNS answers at once: known addresses are used while new ones are fetched, no time is lost on IPv6 where there is none, and an address that is dead is passed over
- Nazowser learns which other sites a site needs and connects to them while the page is still on its way. This stays on the phone and goes with Clear browsing data
- Downloads no longer hang near the end: when one connection crawls or goes silent, another takes over what it had left
- Downloads reach full speed sooner, go on at full speed at once after a pause, and follow a redirect once instead of for every connection
- Nazowser connects the moment you touch a link, a site on the home page or type in the address bar, so the page starts sooner
- The first page after start, or after a change of network, no longer waits for the connection to the DNS server you chose
- On most sites the blocker needs a quarter to an eighth of the time it took to get ready for a page and each frame in it
- After an update of the app the rules you have serve until the new ones are ready
- 62,000 more ad and tracker hosts are blocked, from HaGeZi Light, also those of phone makers and apps
- What is blocked now fails like a host that is not there, instead of getting an empty answer

## 0.2.4

- Passwords: after you sign in to a site, Nazowser offers to keep the password, and one tap fills it in the next time. They stay encrypted in the app, never in an account or a backup. See, add, change and delete them in Settings, Passwords, behind your screen lock
- Find duplicates is offered on the items of a Stock Take too
- The whole app takes on the theme colour: the address bar, the top of every screen, cards, buttons, notes and the number pad switch. Settings, Look has three ways for the bars: Soft, Full, or the colour the page asks for
- User names of sign-in forms are no longer learnt as text you usually type

## 0.2.3

- Find duplicates is offered on the items of a Goods Receiving Note, and no longer on those of a Goods Receiving Record
- Updates shows what changed in the new version and in the one you have, without the older ones

## 0.2.2

- The calculator has a taller top with a grip to move it by
- A long sum on the calculator stays at the number typed last

## 0.2.1

- Find duplicates shows its list below the page, so the last rows can be seen too

## 0.2.0

- Updates: new versions are found, downloaded and installed from Settings, with what changed in each
- Find duplicates: on pages that list items, one tap marks every item that is there more than once and jumps from one to the next (elsewhere: Menu, Find text)
- Pull a page down to load it again
- A field you tap moves to the middle of the screen
- Sites that answered apps with plain words now show their pop-up and go on, as in Chrome
- The calculator opens with a tap on its handle, which can be dragged to the left or the right side; a tap beside it closes it
- The ad blocking and data saving pop-ups open smoothly
- Music and video keep playing when you change tabs, open another section or leave the app, and the tab shows a sound icon

## 0.1.0

- First version
