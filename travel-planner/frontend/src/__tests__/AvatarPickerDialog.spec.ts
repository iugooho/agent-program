import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { UserResponse } from '@/api/schema'
import { uploadAvatar } from '@/api/users'
import AvatarPickerDialog from '@/components/profile/AvatarPickerDialog.vue'
import { AVATAR_MAX_BYTES, AVATAR_PRESETS, validateAvatarFile } from '@/data/avatarPresets'

vi.mock('@/api/users', () => ({ uploadAvatar: vi.fn() }))

const mockedUpload = vi.mocked(uploadAvatar)

describe('AvatarPickerDialog', () => {
  beforeEach(() => {
    mockedUpload.mockReset()
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        blob: async () => new Blob(['tripstar-avatar'], { type: 'image/png' })
      })
    )
  })

  afterEach(() => {
    document.body.style.overflow = ''
    vi.unstubAllGlobals()
  })

  it('旅行头像素材与上传校验规则完整', () => {
    expect(AVATAR_PRESETS).toHaveLength(8)
    expect(new Set(AVATAR_PRESETS.map((item) => item.id)).size).toBe(8)
    expect(AVATAR_PRESETS.every((item) => /^\/avatars\/preset-[a-z]+\.png$/.test(item.image))).toBe(
      true
    )
    expect(validateAvatarFile({ type: 'image/png', size: 1024 })).toBe('')
    expect(validateAvatarFile({ type: 'image/jpeg', size: AVATAR_MAX_BYTES })).toBe('')
    expect(validateAvatarFile({ type: 'image/gif', size: 1024 })).toContain('JPEG 或 PNG')
    expect(validateAvatarFile({ type: 'image/png', size: AVATAR_MAX_BYTES + 1 })).toContain('2MB')
  })

  it('选择山野旅人后上传预设 PNG，并通知资料已保存', async () => {
    const user = {
      id: 2,
      username: 'admin',
      avatarUrl: '/api/v1/users/avatars/new.png'
    } as UserResponse
    mockedUpload.mockResolvedValue(user)
    const wrapper = mount(AvatarPickerDialog, {
      props: { open: true, currentAvatarUrl: '', displayName: '本地管理员' },
      global: { stubs: { teleport: true } }
    })
    await flushPromises()

    expect(wrapper.text()).toContain('选择你的旅行头像')
    expect(wrapper.findAll('.avatar-choice')).toHaveLength(8)
    await wrapper.findAll('.avatar-choice')[1].trigger('click')
    expect(wrapper.find('.avatar-showcase__copy strong').text()).toBe('山野旅人')
    await wrapper.find('.avatar-btn--primary').trigger('click')
    await flushPromises()

    expect(mockedUpload).toHaveBeenCalledTimes(1)
    const file = mockedUpload.mock.calls[0][0]
    expect(file).toBeInstanceOf(File)
    expect(file.name).toBe('tripstar-avatar-mountain.png')
    expect(file.type).toBe('image/png')
    expect(wrapper.emitted('saved')?.[0]?.[0]).toEqual(user)
    expect(wrapper.emitted('update:open')?.[0]).toEqual([false])
    wrapper.unmount()
  })

  it('已有头像时默认展示当前头像，选择新预设后才允许保存', async () => {
    const wrapper = mount(AvatarPickerDialog, {
      props: { open: true, currentAvatarUrl: '/api/v1/users/avatars/current.png' },
      global: { stubs: { teleport: true } }
    })
    await flushPromises()

    expect(wrapper.find('.avatar-showcase__copy strong').text()).toBe('当前头像')
    expect(wrapper.find('.avatar-btn--primary').attributes('disabled')).toBeDefined()
    await wrapper.find('.avatar-choice').trigger('click')
    expect(wrapper.find('.avatar-btn--primary').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })
})
