
> Independent community fork of NielsLee/FoodRecords. Original attribution and the Apache 2.0 license are preserved. The fork installs alongside upstream; export and retain a CSV backup in upstream before importing it in the fork. Never uninstall upstream to install this fork. See [community releases](https://github.com/l610128078/FoodRecords/releases), [NOTICE](NOTICE) and [release signing](docs/release-signing.md). Upstream links below remain for reference.
<span>[中文](README.zh.md)</span> | <span>[Français](README.fr.md)</span> | <span>[English](README.md)</span> <span>[Português](README.pt.md)</span>

***Branch [kmp](https://github.com/NielsLee/FoodRecords/tree/kmp) is tring to convert this Android project to Kotlin-Multiplatform project, If you are interested with KMP, give it a try!***

# Fridgey

A simple recording app for keeping track of the ingredients at home; with just a few simple setup steps, you can start recording. The app will notify you when ingredients are nearing their expiration, so you no longer have to worry about food spoilage at home!

[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png"
alt="Get it on F-Droid"
height="80">](https://f-droid.org/packages/lying.fengfeng.foodrecords/)
Or download the latest version from the [Release page](https://github.com/NielsLee/FoodRecords/releases/latest).

## Implemented Features

<div style="display: flex; flex-direction: row;">
     <img src="https://github.com/NielsLee/FoodRecords/blob/main/metadata/en-US/images/phoneScreenshots/1.png" height="400"> 
     <img src="https://github.com/NielsLee/FoodRecords/blob/main/metadata/en-US/images/phoneScreenshots/2.png" height="400"> 
     <img src="https://github.com/NielsLee/FoodRecords/blob/main/metadata/en-US/images/phoneScreenshots/3.png" height="400"> 
     <img src="https://github.com/NielsLee/FoodRecords/blob/main/metadata/en-US/images/phoneScreenshots/4.png" height="400"> 
</div>

* ✅ Added food records, including name, expiration date, production date (optional), image (optional), category, and notes (optional).
* ✅ Displayed all food cards on the home page sorted in ascending order of expiration date (cards closer to expiration are shown first).
* ✅ Randomly selected a food item from the refrigerator.
* ✅ Sent notifications within the set nearing expiration range (notifications may not always be reliable due to OEM restrictions on app background activities).
* ✅ Export or import food data through csv file
* ✅ Implement a more concise layout option that omits food images to display more food information on the home page.
* ✅ Add quantity and unit to food records.
* ✅ Add a "consume" button (e.g., for eating or using the food for other purposes) to decrement the quantity of food items.


## TODO
* 🟨 A brand new UI designed by a real designer (not a programmer)

<a href='https://ko-fi.com/J3J611C0CZ' target='_blank'><img height='36' style='border:0px;height:36px;' src='https://storage.ko-fi.com/cdn/kofi1.png?v=3' border='0' alt='Buy Me a Coffee at ko-fi.com' /></a>
