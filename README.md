# Daily Glance

A home display for Android TV: your own photos on the right two thirds of the screen, and on the left
the weather, time and date, today's calendar, and what's coming up. It runs as the TV's screensaver,
so it appears whenever the TV sits idle.

It switches between two profiles on its own:

- **Work** (Mon–Fri, 8:00–17:00): work photos and work calendar. Family events can show as just
  "Personal", with times but no details.
- **Home** (evenings, weekends, US federal holidays, and any day your calendar has a PTO,
  Vacation or Out of Office event): family photos and family calendar.

## What's on screen

- Photos from two folders you curate (work and family), each shown whole over a soft blurred fill.
- A left panel tinted from each photo, frosted into the picture (cooler at work, warmer at home).
- Weather icons for now and tomorrow, highs and lows, sunrise and sunset (Open-Meteo, no key needed).
- Apple Calendar events with a coloured dot per calendar; the current or next event is highlighted
  with a countdown ("In 25 min").
- "Coming up": one-off family events and birthdays from iCloud Contacts first, big holidays in the gaps.
- Photo memories: when and where a photo was taken, from the photo itself ("June 2024 · Asheville,
  North Carolina", or "3 years ago today").
- Optional museum art from the Art Institute of Chicago, mixed in with your photos.

## What you need

- An Android TV (tested on a Hisense running Android TV 11) with Developer options and USB debugging on.
- A Mac or Linux computer on the same Wi-Fi.
- The TV tools from [cleanyourtv](https://github.com/Gathin23/cleanyourtv): follow its setup so you
  have its `tools/venv` and can reach your TV. Daily Glance uses its connection scripts.
- For calendar, contacts and birthdays: an Apple ID with an
  [app-specific password](https://support.apple.com/en-us/102654).

## Install

1. Put this folder inside your cleanyourtv folder, so you have `cleanyourtv/daily-glance/`.
2. Build the app (needs JDK 17+ and the Android SDK), or download `dailyglance.apk` from Releases
   into `daily-glance/`:

       cd daily-glance/android && ./gradlew assembleRelease
       cp app/build/outputs/apk/release/app-release.apk ../dailyglance.apk

3. From the cleanyourtv folder, with your TV's address:

       export TV_HOST=192.168.1.50
       daily-glance/glance.sh install

4. Set your location in `daily-glance/config.json` (`"location"`: name, latitude, longitude),
   then `daily-glance/glance.sh config`.

## Commands

    daily-glance/glance.sh install                       install or update, make it the screensaver
    daily-glance/glance.sh icloud                        Apple ID + app-specific password (typing hidden)
    daily-glance/glance.sh status                        what it's doing; lists your calendar names
    daily-glance/glance.sh calendars work "Work"         calendars shown in each profile
    daily-glance/glance.sh calendars home "Family,Work"
    daily-glance/glance.sh calendars pto "Work"          calendars checked for PTO
    daily-glance/glance.sh calendars busy "Family"       at work, shown only as "Personal"
    daily-glance/glance.sh birthdays group "Family"      birthdays from one Contacts group (on / off)
    daily-glance/glance.sh photos work ~/Pictures/work   add photos (--replace clears the old ones first)
    daily-glance/glance.sh photos family ~/Pictures/family
    daily-glance/glance.sh art on|off                    museum art mixed in at work
    daily-glance/glance.sh open                          show it now (Right = next picture, Back = leave)
    daily-glance/glance.sh uninstall                     previous screensaver back, app removed

Photos are converted to JPEG, at most 1920 px, before they go to the TV.

Other settings in `config.json` (then `glance.sh config`): `slide_seconds`, work days and hours,
`extra_holidays` (`day_after_thanksgiving`, `christmas_eve`, `new_years_eve`), `dates_off`
(`"2027-03-15"`), `pto_keywords`, `busy_label`, `countdowns` (`calendars`, `days`, `birthdays`,
`birthday_group`), and `force_profile` (`"work"` or `"home"`) to preview a profile.

## Privacy

- `config.json` holds your app-specific password in plain text, on your computer and on the TV.
  It is listed in `.gitignore`; never commit it. Revoke the password at account.apple.com any time.
- Photos stay on your computer and your TV. Nothing is uploaded anywhere.
- Of your contacts, only names and birthdays are kept on the TV.
- The TV asks Open-Meteo for weather at your location, and the TV's geocoder turns photo
  locations into town names.

## Credits

TV connection tools come from [cleanyourtv](https://github.com/Gathin23/cleanyourtv) by Gathin (MIT).
Weather by [Open-Meteo](https://open-meteo.com). Art from the [Art Institute of Chicago API](https://api.artic.edu).

## License

MIT
