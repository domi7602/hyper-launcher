use jni::objects::{JClass, JLongArray, JObject, JString, JValue};
use jni::{JNIEnv, JavaVM};

fn with_env<F, R>(f: F) -> Option<R>
where
    F: FnOnce(&mut JNIEnv, &JObject) -> jni::errors::Result<R>,
{
    let ctx = ndk_context::android_context();
    let vm = unsafe { JavaVM::from_raw(ctx.vm().cast()) }.ok()?;
    let mut env = vm.attach_current_thread().ok()?;
    let context = unsafe { JObject::from_raw(ctx.context().cast()) };
    // Der Context ist eine globale Referenz aus ndk-context und darf nicht
    // als Local-Ref freigegeben werden.
    let context = std::mem::ManuallyDrop::new(context);

    let result = env.with_local_frame(16, |env| f(env, &context));
    if let Err(err) = &result {
        log::error!("JNI-Fehler: {:?}", err);
        if env.exception_check().unwrap_or(false) {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
    }
    result.ok()
}

fn find_bridge_class<'a>(
    env: &mut JNIEnv<'a>,
    context: &JObject,
) -> jni::errors::Result<JClass<'a>> {
    let class_loader = env
        .call_method(context, "getClassLoader", "()Ljava/lang/ClassLoader;", &[])?
        .l()?;
    let class_name = env.new_string("com.hyperlauncher.app.AndroidBridge")?;
    let class_obj = env
        .call_method(
            &class_loader,
            "loadClass",
            "(Ljava/lang/String;)Ljava/lang/Class;",
            &[JValue::Object(&class_name)],
        )?
        .l()?;
    Ok(JClass::from(class_obj))
}

fn bridge_string(method: &str) -> Option<String> {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let result = env.call_static_method(
            class,
            method,
            "(Landroid/content/Context;)Ljava/lang/String;",
            &[JValue::Object(context)],
        )?;
        let value = result.l()?;
        let text = JString::from(value);
        let java_text = env.get_string(&text)?;
        Ok(java_text.into())
    })
}

pub fn installed_apps() -> Option<String> {
    bridge_string("getInstalledApps")
}

pub fn badge_counts() -> Option<String> {
    bridge_string("badgeCounts")
}

fn app_action(method: &str, package_name: &str, class_name: &str, profile: Option<i64>) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let package = env.new_string(package_name)?;
        let class_name = env.new_string(class_name)?;
        env.call_static_method(
            class,
            method,
            "(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;J)Z",
            &[
                JValue::Object(context),
                JValue::Object(&package),
                JValue::Object(&class_name),
                JValue::Long(profile.unwrap_or(-1)),
            ],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn launch_app(package: &str, class_name: &str, profile: Option<i64>) -> bool {
    app_action("launchApp", package, class_name, profile)
}

pub fn app_details(package: &str, class_name: &str, profile: Option<i64>) -> bool {
    app_action("appDetails", package, class_name, profile)
}

pub fn uninstall(package: &str) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let package = env.new_string(package)?;
        env.call_static_method(
            class,
            "uninstall",
            "(Landroid/content/Context;Ljava/lang/String;)Z",
            &[JValue::Object(context), JValue::Object(&package)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn files_dir() -> String {
    bridge_string("filesDir")
        .unwrap_or_else(|| "/data/user/0/com.hyperlauncher.app/files".to_string())
}

pub fn insets_dp() -> (f32, f32) {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let top = env
            .call_static_method(
                &class,
                "topInset",
                "(Landroid/content/Context;)F",
                &[JValue::Object(context)],
            )?
            .f()?;
        let bottom = env
            .call_static_method(
                &class,
                "bottomInset",
                "(Landroid/content/Context;)F",
                &[JValue::Object(context)],
            )?
            .f()?;
        Ok((top, bottom))
    })
    .unwrap_or((0.0, 0.0))
}

pub fn signals() -> Option<crate::Signals> {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let result = env
            .call_static_method(
                class,
                "signals",
                "(Landroid/content/Context;)[J",
                &[JValue::Object(context)],
            )?
            .l()?;
        let mut values = [0; 9];
        env.get_long_array_region(JLongArray::from(result), 0, &mut values)?;
        let [back, home, pause, catalog, dark, badges, foreground, appearance, widgets] = values;
        Ok(crate::Signals {
            back,
            home,
            pause,
            catalog,
            dark: dark != 0,
            badges,
            foreground: foreground != 0,
            appearance,
            widgets,
        })
    })
}

pub fn system_screen(screen: i32) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "systemScreen",
            "(Landroid/content/Context;I)Z",
            &[JValue::Object(context), JValue::Int(screen)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn pull_down(right_side: bool) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "pullDown",
            "(Landroid/content/Context;Z)Z",
            &[JValue::Object(context), JValue::Bool(u8::from(right_side))],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn request_hidden_auth() -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "requestHiddenAuth",
            "(Landroid/content/Context;)Z",
            &[JValue::Object(context)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn take_hidden_auth_result() -> i32 {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "takeHiddenAuthResult",
            "(Landroid/content/Context;)I",
            &[JValue::Object(context)],
        )?
        .i()
    })
    .unwrap_or(0)
}

pub fn dismiss_keyboard() {
    let _ = with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "dismissKeyboard",
            "(Landroid/content/Context;)V",
            &[JValue::Object(context)],
        )?;
        Ok(())
    });
}

pub fn take_agent_command() -> Option<String> {
    bridge_string("takeAgentCommand").filter(|command| !command.is_empty())
}

pub fn finish_agent_command(id: i64, response: &str) {
    let _ = with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let response = env.new_string(response)?;
        env.call_static_method(
            class,
            "finishAgentCommand",
            "(Landroid/content/Context;JLjava/lang/String;)V",
            &[
                JValue::Object(context),
                JValue::Long(id),
                JValue::Object(&response),
            ],
        )?;
        Ok(())
    });
}
pub fn take_appearance_event() -> Option<String> {
    bridge_string("takeAppearanceEvent").filter(|event| !event.is_empty())
}

pub fn wallpaper_accent() -> Option<String> {
    bridge_string("wallpaperAccent").filter(|color| color.len() == 7 && color.starts_with('#'))
}

pub fn icon_packs() -> Option<String> {
    bridge_string("iconPacks")
}

pub fn icon_cache_info() -> Option<String> {
    bridge_string("iconCacheInfo")
}

pub fn clear_icon_cache() -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "clearIconCache",
            "(Landroid/content/Context;)Z",
            &[JValue::Object(context)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn delete_icon_pack(id: &str) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let id = env.new_string(id)?;
        env.call_static_method(
            class,
            "deleteIconPack",
            "(Landroid/content/Context;Ljava/lang/String;)Z",
            &[JValue::Object(context), JValue::Object(&id)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn pick_icon_pack() -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "pickIconPack",
            "(Landroid/content/Context;)Z",
            &[JValue::Object(context)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn pick_custom_icon(component: &str) -> bool {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let component = env.new_string(component)?;
        env.call_static_method(
            class,
            "pickCustomIcon",
            "(Landroid/content/Context;Ljava/lang/String;)Z",
            &[JValue::Object(context), JValue::Object(&component)],
        )?
        .z()
    })
    .unwrap_or(false)
}

pub fn refresh_catalog() {
    let _ = with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "refreshCatalog",
            "(Landroid/content/Context;)V",
            &[JValue::Object(context)],
        )?;
        Ok(())
    });
}

pub fn widget_providers() -> Option<String> {
    bridge_string("widgetProviders")
}

pub fn bind_widget(provider: &str) -> Option<i32> {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let provider = env.new_string(provider)?;
        let id = env
            .call_static_method(
                class,
                "bindWidget",
                "(Landroid/content/Context;Ljava/lang/String;)I",
                &[JValue::Object(context), JValue::Object(&provider)],
            )?
            .i()?;
        Ok((id >= 0).then_some(id))
    })
    .flatten()
}

pub fn remove_android_widget(id: i32) {
    let _ = with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        env.call_static_method(
            class,
            "removeAndroidWidget",
            "(Landroid/content/Context;I)V",
            &[JValue::Object(context), JValue::Int(id)],
        )?;
        Ok(())
    });
}

pub fn widget_label(provider: &str) -> Option<String> {
    with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let provider = env.new_string(provider)?;
        let result = env
            .call_static_method(
                class,
                "widgetLabel",
                "(Landroid/content/Context;Ljava/lang/String;)Ljava/lang/String;",
                &[JValue::Object(context), JValue::Object(&provider)],
            )?
            .l()?;
        let text = JString::from(result);
        let java_text = env.get_string(&text)?;
        let label: String = java_text.into();
        Ok(label)
    })
    .filter(|label| !label.is_empty())
}

pub fn sync_android_widgets(layout: &str) {
    let _ = with_env(|env, context| {
        let class = find_bridge_class(env, context)?;
        let layout = env.new_string(layout)?;
        env.call_static_method(
            class,
            "syncAndroidWidgets",
            "(Landroid/content/Context;Ljava/lang/String;)V",
            &[JValue::Object(context), JValue::Object(&layout)],
        )?;
        Ok(())
    });
}

pub fn take_widget_event() -> Option<String> {
    bridge_string("takeWidgetEvent").filter(|event| !event.is_empty())
}
