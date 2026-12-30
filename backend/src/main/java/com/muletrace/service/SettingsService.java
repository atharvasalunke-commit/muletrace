package com.muletrace.service;

import com.muletrace.entity.RolloutMode;
import com.muletrace.entity.SystemSetting;
import com.muletrace.repository.SystemSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettingsService {

    public static final String ROLLOUT_MODE_KEY = "rollout_mode";

    private final SystemSettingRepository settings;
    private final AuditLogService audit;

    public SettingsService(SystemSettingRepository settings, AuditLogService audit) {
        this.settings = settings;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public RolloutMode rolloutMode() {
        return settings.findById(ROLLOUT_MODE_KEY)
                .map(s -> RolloutMode.valueOf(s.getSettingValue()))
                .orElse(RolloutMode.AUTO_HOLD);
    }

    @Transactional
    public RolloutMode setRolloutMode(RolloutMode mode, String actor) {
        SystemSetting setting = settings.findById(ROLLOUT_MODE_KEY)
                .orElseGet(() -> new SystemSetting(ROLLOUT_MODE_KEY, mode.name(), actor));
        String previous = setting.getSettingValue();
        setting.update(mode.name(), actor);
        settings.save(setting);
        audit.record("MODE_CHANGED", actor, null, null,
                "Rollout mode changed from " + previous + " to " + mode.name());
        return mode;
    }

    @Transactional
    public void resetDefault() {
        SystemSetting setting = settings.findById(ROLLOUT_MODE_KEY)
                .orElseGet(() -> new SystemSetting(ROLLOUT_MODE_KEY, RolloutMode.AUTO_HOLD.name(), "system"));
        setting.update(RolloutMode.AUTO_HOLD.name(), "system");
        settings.save(setting);
    }
}
